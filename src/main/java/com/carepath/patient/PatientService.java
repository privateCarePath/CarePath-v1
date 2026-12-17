package com.carepath.patient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.carepath.audit.AuditAction;
import com.carepath.audit.AuditPatientAccess;
import com.carepath.domain.Person;
import com.carepath.identity.NationalIdParser;
import com.carepath.identity.ParsedNationalId;
import com.carepath.repository.PatientRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.PersonIdentityService;
import com.carepath.tenant.TenantContext;
import com.carepath.tenant.TenantIsolationException;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.PatientSummary;
import com.carepath.web.dto.RegisterPatientRequest;

import org.springframework.beans.factory.annotation.Autowired;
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

    private final PatientRepository patients;
    private final PatientFileNumbers fileNumbers;
    private final PersonIdentityService persons;
    private final ArabicNameNormalizer names;
    private final Clock clock;

    @Autowired
    public PatientService(PatientRepository patients, PatientFileNumbers fileNumbers, PersonIdentityService persons,
                          ArabicNameNormalizer names) {
        this(patients, fileNumbers, persons, names, Clock.system(CAIRO));
    }

    PatientService(PatientRepository patients, PatientFileNumbers fileNumbers, PersonIdentityService persons,
                   ArabicNameNormalizer names, Clock clock) {
        this.patients = patients;
        this.fileNumbers = fileNumbers;
        this.persons = persons;
        this.names = names;
        this.clock = clock;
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
