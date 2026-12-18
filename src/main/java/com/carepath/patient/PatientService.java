package com.carepath.patient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.carepath.audit.AuditAction;
import com.carepath.audit.AuditPatientAccess;
import com.carepath.cache.PatientLookupCache;
import com.carepath.config.RateLimitConfig;
import com.carepath.domain.Person;
import com.carepath.identity.NationalIdParser;
import com.carepath.identity.ParsedNationalId;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.PersonRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.PersonIdentityService;
import com.carepath.tenant.TenantContext;
import com.carepath.tenant.TenantIsolationException;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.PatientSearchResponse;
import com.carepath.web.dto.PatientSummary;
import com.carepath.web.dto.RegisterPatientRequest;
import com.carepath.web.dto.UpdatePatientRequest;

import jakarta.persistence.criteria.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Patients of the signed-in clinic (A4). Every method runs for the clinic bound in
 * {@link TenantContext}, writes in one transaction, and is audited in that same
 * transaction ({@link AuditPatientAccess}).
 */
@Service
public class PatientService {

    /** Ages and the minor rule are counted in Egypt's calendar day, not the server's. */
    static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    /** Beta: patients under 21 wait for guardianship (ID-R5). */
    static final int ADULT_AGE = 21;

    private static final int CANDIDATE_LIMIT = 5;

    /** The most rows one search returns; more matches set {@code truncated}. */
    static final int SEARCH_CAP = 50;

    /** A person id no row has: an unknown number still runs the patient query, so both misses cost the same. */
    private static final long NO_SUCH_PERSON = -1L;

    private final PatientRepository patients;
    private final PatientFileNumbers fileNumbers;
    private final PersonIdentityService persons;
    private final PersonRepository personRows;
    private final NationalIdHasher hasher;
    private final ArabicNameNormalizer names;
    private final PatientLookupCache lookupCache;
    private final RateLimiter lookupLimiter;
    private final Clock clock;

    @Autowired
    public PatientService(PatientRepository patients, PatientFileNumbers fileNumbers, PersonIdentityService persons,
                          PersonRepository personRows, NationalIdHasher hasher, ArabicNameNormalizer names,
                          PatientLookupCache lookupCache, RateLimitConfig rateLimits,
                          CarePathSecurityProperties properties) {
        this(patients, fileNumbers, persons, personRows, hasher, names, lookupCache,
                lookupLimiter(rateLimits, properties), Clock.system(CAIRO));
    }

    PatientService(PatientRepository patients, PatientFileNumbers fileNumbers, PersonIdentityService persons,
                   PersonRepository personRows, NationalIdHasher hasher, ArabicNameNormalizer names,
                   PatientLookupCache lookupCache, RateLimiter lookupLimiter, Clock clock) {
        this.patients = patients;
        this.fileNumbers = fileNumbers;
        this.persons = persons;
        this.personRows = personRows;
        this.hasher = hasher;
        this.names = names;
        this.lookupCache = lookupCache;
        this.lookupLimiter = lookupLimiter;
        this.clock = clock;
    }

    private static RateLimiter lookupLimiter(RateLimitConfig rateLimits, CarePathSecurityProperties properties) {
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getPatientLookupStaff();
        return rateLimits.limiter("patient-lookup-staff", bucket.getCapacity(), bucket.getWindow(), FailMode.CLOSED);
    }

    /**
     * Registers a patient at the bound clinic.
     *
     * <p>Order matters. The clinic's file-number counter is taken first: its row lock
     * makes registrations at one clinic run one at a time, so the duplicate checks
     * below see every patient committed before this one, and two desks registering
     * the same person get one 201 and one {@code PATIENT_EXISTS}. Then the exact
     * duplicate (the same person, or the same passport, at this clinic), then the
     * soft one (the same normalised name with the same mobile or birth date), which
     * the desk may confirm past.
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.REGISTER_PATIENT, patient = "#result.id()")
    public PatientResponse register(RegisterPatientRequest request) {
        long facilityId = boundFacility();
        LocalDate today = LocalDate.now(clock);
        boolean byPassport = Patient.PASSPORT.equals(request.identifierType());
        ParsedNationalId nationalId = null;
        if (byPassport) {
            if (!Boolean.TRUE.equals(request.adultAttested())) {
                throw new DomainException(DomainError.ADULT_ATTESTATION_REQUIRED);
            }
        } else {
            nationalId = NationalIdParser.parse(request.nationalId(), today);
            if (Period.between(nationalId.dateOfBirth(), today).getYears() < ADULT_AGE) {
                throw new DomainException(DomainError.MINOR_NOT_SUPPORTED_IN_BETA);
            }
        }

        long fileNo = fileNumbers.next(facilityId);
        String normalizedName = names.normalize(request.fullName());

        Patient patient;
        if (byPassport) {
            patients.findByIdentifierTypeAndPassportNumber(Patient.PASSPORT, request.passportNumber())
                    .ifPresent(existing -> {
                        throw DuplicatePatientException.exists(summary(existing, today));
                    });
            requireNoSoftDuplicate(request, normalizedName, null, today);
            Person person = persons.createWithoutNationalId(request.fullName(), null);
            patient = Patient.byPassport(person.getId(), fileNo, request.passportNumber());
        } else {
            Person person = persons.findOrCreateByNationalId(nationalId, request.fullName(), request.phone());
            patients.findByPersonId(person.getId()).ifPresent(existing -> {
                throw DuplicatePatientException.exists(summary(existing, today));
            });
            requireNoSoftDuplicate(request, normalizedName, nationalId.dateOfBirth(), today);
            patient = Patient.byNationalId(person.getId(), fileNo, nationalId.dateOfBirth(), nationalId.gender(),
                    nationalId.governorateCode());
        }
        patient.rename(request.fullName(), normalizedName);
        patient.setPhone(request.phone());
        patient.setAddress(request.address());
        patient.setGovernorate(request.governorate());
        return response(patients.save(patient), today);
    }

    /**
     * Logs the patients a refused registration showed ({@code match} or {@code candidates}).
     * The refusal rolls back with everything it wrote, but the desk has seen those
     * patients, and no patient is shown without a row. The caller runs this after
     * {@link #register} has rolled back, so it is its own short transaction and holds
     * no lock; if the row cannot be written, the 409 is not sent.
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#refused.shownIds()")
    public void recordShown(DuplicatePatientException refused) {
        boundFacility();
    }

    /**
     * Finds the one patient a national ID names at the bound clinic.
     *
     * <p>"No person holds this number" and "that person is not a patient here" are the
     * same 404 with the same body, and both paths run the person query and the
     * patient query, so neither the answer nor its cost says whether the person is
     * registered at another clinic. The cache only shortens how the row is found:
     * its id is re-read through the tenant filter, and the result is audited either way.
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#result.id()")
    public PatientSummary lookup(String nationalId) {
        long facilityId = boundFacility();
        if (!lookupLimiter.tryConsume("user:" + currentUserId())) {
            throw new DomainException(DomainError.PATIENT_LOOKUP_RATE_LIMITED);
        }
        LocalDate today = LocalDate.now(clock);
        ParsedNationalId parsed = NationalIdParser.parse(nationalId, today);
        String hash = hasher.hash(parsed.digits());
        Patient patient = lookupCache.findPatientId(facilityId, hash)
                .flatMap(patients::findById)
                .orElseGet(() -> {
                    long personId = personRows.findByNationalIdHash(hash).map(Person::getId).orElse(NO_SUCH_PERSON);
                    Patient found = patients.findByPersonId(personId)
                            .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
                    lookupCache.store(facilityId, hash, found.getId());
                    return found;
                });
        return summary(patient, today);
    }

    /**
     * Searches the bound clinic: a file number alone (exact), or a name with at least
     * one of mobile, birth date or sex. Always a list, never an auto-opened file; at
     * most {@link #SEARCH_CAP} rows, each audited (only what was shown).
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#result.items().![id()]")
    public PatientSearchResponse search(String q, String phone, String birthDate, String gender, String fileNo) {
        boundFacility();
        LocalDate today = LocalDate.now(clock);
        String file = PatientInput.number(fileNo);
        String name = PatientInput.text(q);
        String mobile = PatientInput.number(phone);
        String sex = PatientInput.text(gender);
        String born = PatientInput.text(birthDate);
        if (file != null) {
            if (name != null || mobile != null || sex != null || born != null || !file.matches("[0-9]{1,18}")) {
                throw new DomainException(DomainError.INVALID_PATIENT_SEARCH);
            }
            List<PatientSummary> items = patients.findByFileNo(Long.parseLong(file))
                    .map(p -> List.of(summary(p, today))).orElse(List.of());
            return new PatientSearchResponse(items, false);
        }
        if (name == null || (mobile == null && sex == null && born == null) || holdsLongNumber(name)) {
            throw new DomainException(DomainError.INVALID_PATIENT_SEARCH);
        }
        if ((mobile != null && !mobile.matches("01[0125][0-9]{8}")) || (sex != null && !sex.matches("[MF]"))) {
            throw new DomainException(DomainError.INVALID_PATIENT_SEARCH);
        }
        LocalDate bornOn = parseDate(born);
        String pattern = "%" + escapeLike(names.normalize(name)) + "%";
        Specification<Patient> criteria = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.like(root.get("normalizedFullName"), pattern, '\\'));
            if (mobile != null) {
                where.add(cb.equal(root.get("phone"), mobile));
            }
            if (sex != null) {
                where.add(cb.equal(root.get("gender"), sex));
            }
            if (bornOn != null) {
                where.add(cb.equal(root.get("birthDate"), bornOn));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        List<Patient> found = patients.findBy(criteria,
                query -> query.sortBy(Sort.by("fullName", "id")).limit(SEARCH_CAP + 1).all());
        boolean truncated = found.size() > SEARCH_CAP;
        List<PatientSummary> items = found.stream().limit(SEARCH_CAP).map(p -> summary(p, today)).toList();
        return new PatientSearchResponse(items, truncated);
    }

    /** Opens a patient's file at the bound clinic; another clinic's patient is not found. */
    @Transactional
    @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#result.id()")
    public PatientResponse profile(long patientId) {
        boundFacility();
        return response(find(patientId), LocalDate.now(clock));
    }

    /**
     * Edits a patient's details. What the national ID decided (identifier, birth date,
     * sex, governorate) cannot change; the identifier fields are compared, not applied.
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.UPDATE_PATIENT, patient = "#result.id()")
    public PatientResponse update(long patientId, UpdatePatientRequest request) {
        boundFacility();
        Patient patient = find(patientId);
        requireUnchangedIdentity(patient, request);
        if (request.fullName() != null) {
            patient.rename(request.fullName(), names.normalize(request.fullName()));
        }
        if (request.phone() != null) {
            patient.setPhone(request.phone());
        }
        apply(request.address(), patient::setAddress);
        apply(request.governorate(), patient::setGovernorate);
        apply(request.occupation(), patient::setOccupation);
        apply(request.maritalStatus(), patient::setMaritalStatus);
        apply(request.emergencyContactName(), patient::setEmergencyContactName);
        apply(request.emergencyContactPhone(), patient::setEmergencyContactPhone);
        apply(request.emergencyContactRelation(), patient::setEmergencyContactRelation);
        apply(request.bloodType(), patient::setBloodType);
        return response(patients.save(patient), LocalDate.now(clock));
    }

    private void requireUnchangedIdentity(Patient patient, UpdatePatientRequest request) {
        boolean byPassport = Patient.PASSPORT.equals(patient.getIdentifierType());
        if (request.identifierType() != null && !request.identifierType().equals(patient.getIdentifierType())) {
            throw new DomainException(DomainError.IMMUTABLE_FIELD);
        }
        if (request.passportNumber() != null
                && !(byPassport && request.passportNumber().equals(patient.getPassportNumber()))) {
            throw new DomainException(DomainError.IMMUTABLE_FIELD);
        }
        // Refused without comparing, even when it is the number on file: an answer that differs
        // for the right number would let staff test guesses at it (review #7, finding B2).
        if (request.nationalId() != null) {
            throw new DomainException(DomainError.IMMUTABLE_FIELD);
        }
    }

    /** Null leaves the field; blank clears it. */
    private static void apply(String value, Consumer<String> setter) {
        if (value != null) {
            setter.accept(value.isEmpty() ? null : value);
        }
    }

    private Patient find(long patientId) {
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /**
     * Ten or more digits (any script) in a name: an ID or phone number, which belongs in a
     * request body, not a search URL (review #7, finding B6). Refused so no client relies on it.
     */
    private static boolean holdsLongNumber(String name) {
        return name.codePoints().filter(Character::isDigit).count() >= 10;
    }

    private static LocalDate parseDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new DomainException(DomainError.INVALID_PATIENT_SEARCH);
        }
    }

    /** {@code %} and {@code _} in a typed name are letters, not wildcards. */
    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        throw new IllegalStateException("No authenticated staff member is bound to the current request");
    }

    private void requireNoSoftDuplicate(RegisterPatientRequest request, String normalizedName, LocalDate birthDate,
                                        LocalDate today) {
        if (request.acknowledgeDuplicateWarning()) {
            return;
        }
        Map<Long, Patient> candidates = new LinkedHashMap<>();
        patients.findTop5ByNormalizedFullNameAndPhoneOrderByIdAsc(normalizedName, request.phone())
                .forEach(p -> candidates.putIfAbsent(p.getId(), p));
        if (birthDate != null) {
            patients.findTop5ByNormalizedFullNameAndBirthDateOrderByIdAsc(normalizedName, birthDate)
                    .forEach(p -> candidates.putIfAbsent(p.getId(), p));
        }
        if (!candidates.isEmpty()) {
            List<PatientSummary> shown = new ArrayList<>();
            for (Patient candidate : candidates.values()) {
                if (shown.size() == CANDIDATE_LIMIT) {
                    break;
                }
                shown.add(summary(candidate, today));
            }
            throw DuplicatePatientException.possible(shown);
        }
    }

    static Integer age(LocalDate birthDate, LocalDate today) {
        return birthDate == null ? null : Period.between(birthDate, today).getYears();
    }

    static PatientSummary summary(Patient patient, LocalDate today) {
        return new PatientSummary(patient.getId(), patient.getFileNo(), patient.getFullName(),
                age(patient.getBirthDate(), today), patient.getGender(), PatientInput.lastFour(patient.getPhone()));
    }

    static PatientResponse response(Patient patient, LocalDate today) {
        return new PatientResponse(patient.getId(), patient.getFileNo(), patient.getFullName(),
                patient.getIdentifierType(), patient.getPassportNumber(), patient.getBirthDate(),
                age(patient.getBirthDate(), today), patient.getGender(), patient.getBirthGovernorate(),
                patient.getPhone(), patient.getAddress(), patient.getGovernorate(), patient.getOccupation(),
                patient.getMaritalStatus(), patient.getEmergencyContactName(), patient.getEmergencyContactPhone(),
                patient.getEmergencyContactRelation(), patient.getBloodType(), patient.getCreatedAt());
    }

    private static long boundFacility() {
        Long facilityId = TenantContext.get();
        if (facilityId == null) {
            throw new TenantIsolationException("No clinic is bound for a patient operation");
        }
        return facilityId;
    }
}
