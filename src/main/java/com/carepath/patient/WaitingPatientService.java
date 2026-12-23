package com.carepath.patient;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import com.carepath.audit.AuditAction;
import com.carepath.audit.AuditPatientAccess;
import com.carepath.repository.PatientRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;
import com.carepath.web.dto.AddIdentityRequest;
import com.carepath.web.dto.OpenWithoutIdRequest;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.WaitingPatient;
import com.carepath.web.dto.WaitingPatientPage;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Files opened for someone whose ID isn't known, until it is (EMG-1 to 3). */
@Service
public class WaitingPatientService {

    static final int DEFAULT_SIZE = 10;
    static final int MAX_SIZE = 100;

    private final PatientRepository patients;
    private final PatientFileNumbers fileNumbers;
    private final PatientDuplicates duplicates;
    private final PatientIdentities identities;
    private final PatientFiles files;
    private final ArabicNameNormalizer names;
    private final Clock clock = Clock.system(PatientService.CAIRO);

    public WaitingPatientService(PatientRepository patients, PatientFileNumbers fileNumbers,
                                 PatientDuplicates duplicates, PatientIdentities identities,
                                 PatientFiles files, ArabicNameNormalizer names) {
        this.patients = patients;
        this.fileNumbers = fileNumbers;
        this.duplicates = duplicates;
        this.identities = identities;
        this.files = files;
        this.names = names;
    }

    /** Opens a file with whatever is known, which may be nothing. It has the clinic's next number and no person. */
    @Transactional
    @AuditPatientAccess(action = AuditAction.REGISTER_PATIENT, patient = "#result.id()")
    public PatientResponse open(OpenWithoutIdRequest request) {
        LocalDate today = LocalDate.now(clock);
        long fileNo = fileNumbers.next(CurrentStaff.clinicId());
        String normalizedName = request.fullName() == null ? null : names.normalize(request.fullName());
        if (!request.acknowledgeDuplicateWarning()) {
            duplicates.requireNone(normalizedName, request.phone(), null, null, today);
        }
        Patient file = Patient.withoutId(fileNo, request.gender(), request.description());
        file.rename(request.fullName(), normalizedName);
        file.setPhone(request.phone());
        return PatientService.response(patients.save(file), files, today);
    }

    /**
     * Gives a waiting file its ID, name and mobile; from then on it is a patient's file like any other,
     * with the same number and visits. The clinic's file-number lock comes first, as in a registration:
     * of two desks that give one person two files, the second is told about the first one's.
     */
    @Transactional
    @AuditPatientAccess(action = AuditAction.PATIENT_ID_ADDED, patient = "#result.id()")
    public PatientResponse addIdentity(long patientId, AddIdentityRequest request) {
        LocalDate today = LocalDate.now(clock);
        PatientIdentities.Checked id = identities.check(request.identifierType(), request.nationalId(),
                request.passportNumber(), request.adultAttested(), today);
        fileNumbers.lock(CurrentStaff.clinicId());
        Patient file = patients.findById(patientId)
                .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
        if (!file.isWithoutId()) {
            throw new DomainException(DomainError.PATIENT_HAS_ID);
        }
        if (file.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        long personId = identities.claim(id, request.fullName(), request.phone(), today);
        String normalizedName = names.normalize(request.fullName());
        if (!request.acknowledgeDuplicateWarning()) {
            duplicates.requireNone(normalizedName, request.phone(), id.birthDate(), patientId, today);
        }
        file.identify(id, personId);
        file.rename(request.fullName(), normalizedName);
        file.setPhone(request.phone());
        return PatientService.response(patients.save(file), files, today);
    }

    /** The clinic's files that wait for an ID, newest first. Each one shown is logged, like a search result. */
    @Transactional
    @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#result.items().![id()]")
    public WaitingPatientPage waiting(String cursorToken, Integer size) {
        CurrentStaff.clinicId();
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        KeysetCursor after = KeysetCursor.decode(cursorToken);
        if (after == null) {
            after = KeysetCursor.START;
        }
        List<Patient> found = patients.findWaitingAfter(after.at(), after.id(), Limit.of(pageSize + 1));
        List<Patient> shown = found.stream().limit(pageSize).toList();
        String next = found.size() <= pageSize ? null
                : new KeysetCursor(shown.getLast().getCreatedAt(), shown.getLast().getId()).encode();
        return new WaitingPatientPage(shown.stream().map(WaitingPatientService::view).toList(),
                patients.countWaiting(), next);
    }

    private static WaitingPatient view(Patient file) {
        return new WaitingPatient(file.getId(), file.getFileNo(), file.getFullName(), file.getGender(),
                file.getDescription(), file.getCreatedAt());
    }
}
