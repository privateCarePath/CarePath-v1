package com.carepath.patient;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.repository.PatientRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.PatientResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A doctor says that a file without an ID is a patient who already has a file here, or takes it back
 * (EMG-4, 11). Only the link changes: visits are append-only and stay in the file they were written in.
 */
@Service
public class PatientLinkService {

    private final PatientRepository patients;
    private final PatientFileNumbers fileNumbers;
    private final PatientFiles files;
    private final StaffGrants grants;
    private final DoctorGate gate;
    private final AccessLogWriter accessLog;
    private final Clock clock = Clock.system(PatientService.CAIRO);

    public PatientLinkService(PatientRepository patients, PatientFileNumbers fileNumbers, PatientFiles files,
                              StaffGrants grants, DoctorGate gate, AccessLogWriter accessLog) {
        this.patients = patients;
        this.fileNumbers = fileNumbers;
        this.files = files;
        this.grants = grants;
        this.gate = gate;
        this.accessLog = accessLog;
    }

    /** Links the file to the main one, which must have an ID, so that links form no chain. */
    @Transactional
    public PatientResponse link(long patientId, long mainPatientId) {
        lockAsDoctor();
        Patient file = find(patientId);
        Patient main = find(mainPatientId);
        if (!file.isWithoutId()) {
            throw new DomainException(DomainError.PATIENT_HAS_ID);
        }
        if (file.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        if (main.isWithoutId()) {
            throw new DomainException(DomainError.PATIENT_LINK_NEEDS_ID);
        }
        file.linkTo(main.getId());
        return saved(file, main.getId(), AuditAction.PATIENT_FILES_LINKED);
    }

    /** Takes a link back: the file waits for an ID again. */
    @Transactional
    public PatientResponse unlink(long patientId) {
        lockAsDoctor();
        Patient file = find(patientId);
        Long mainId = file.getMainPatientId();
        if (mainId == null) {
            throw new DomainException(DomainError.PATIENT_NOT_LINKED);
        }
        file.linkTo(null);
        return saved(file, mainId, AuditAction.PATIENT_FILES_UNLINKED);
    }

    /** The clinic's file-number lock, so that a link and an ID can't both be given to one file. */
    private void lockAsDoctor() {
        grants.active(StaffType.DOCTOR).orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        gate.requireVerified(CurrentStaff.caller().userId());
        fileNumbers.lock(CurrentStaff.clinicId());
    }

    private Patient find(long patientId) {
        return patients.findById(patientId)
                .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /** Both files are named in the access log: each one's reader sees something new. */
    private PatientResponse saved(Patient file, long mainId, AuditAction action) {
        Patient saved = patients.save(file);
        accessLog.recordStaffAccess(action, List.of(file.getId(), mainId));
        return PatientService.response(saved, files, LocalDate.now(clock));
    }
}
