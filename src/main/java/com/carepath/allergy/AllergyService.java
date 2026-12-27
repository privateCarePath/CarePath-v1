package com.carepath.allergy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.patient.Patient;
import com.carepath.patient.PatientFileNumbers;
import com.carepath.patient.PatientFiles;
import com.carepath.repository.AllergyEntryRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.AllergyListResponse;
import com.carepath.web.dto.PatientFileRef;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A patient's allergies at the bound clinic (design 2026-12-27). Rows are only ever added: what the list says
 * now is worked out by {@link AllergyPicture}. The patient's own file and the emergency files linked to it have
 * one list, whichever of them is asked for (ALG-8).
 *
 * <p>Every change takes the clinic's file-number lock first, as linking two files does, so that what a change
 * checked still holds when it is written.
 */
@Service
public class AllergyService {

    /** Allergies that can stand in one patient's list. */
    static final int MAX_STANDING = 50;

    private final AllergyEntryRepository entries;
    private final PatientRepository patients;
    private final PatientFiles files;
    private final PatientFileNumbers fileNumbers;
    private final StaffGrants grants;
    private final ArabicNameNormalizer spelling;
    private final AllergyViews views;
    private final AccessLogWriter accessLog;

    AllergyService(AllergyEntryRepository entries, PatientRepository patients, PatientFiles files,
                   PatientFileNumbers fileNumbers, StaffGrants grants, ArabicNameNormalizer spelling,
                   AllergyViews views, AccessLogWriter accessLog) {
        this.entries = entries;
        this.patients = patients;
        this.files = files;
        this.fileNumbers = fileNumbers;
        this.grants = grants;
        this.spelling = spelling;
        this.views = views;
        this.accessLog = accessLog;
    }

    /** The list, with one access-log row on each file it comes from. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @Transactional
    public AllergyListResponse list(long patientId) {
        requireCareGrant();
        return answer(find(patientId), AuditAction.VIEW_ALLERGIES);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @Transactional
    public AllergyListResponse add(long patientId, String substance, String reaction) {
        StaffType job = requireCareGrant();
        Patient file = lockForNewLine(patientId);
        String named = substance.trim();
        List<AllergyRecord> standing = picture(files.together(file)).allergies();
        requireNotListed(named, standing);
        if (standing.size() >= MAX_STANDING) {
            throw new DomainException(DomainError.ALLERGY_LIMIT);
        }
        write(file, AllergyKind.ALLERGY, named, trimToNull(reaction), job);
        return answer(file, AuditAction.UPDATE_ALLERGIES);
    }

    /** The patient was asked and knows of none (ALG-6). Said twice, the first one stays. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @Transactional
    public AllergyListResponse noneKnown(long patientId) {
        StaffType job = requireCareGrant();
        Patient file = lockForNewLine(patientId);
        switch (picture(files.together(file)).state()) {
            case LISTED -> throw new DomainException(DomainError.ALLERGY_STANDS);
            case NONE_KNOWN -> {
                return answer(file, AuditAction.VIEW_ALLERGIES);
            }
            case NOT_RECORDED -> write(file, AllergyKind.NONE_KNOWN, null, null, job);
        }
        return answer(file, AuditAction.UPDATE_ALLERGIES);
    }

    // ------------------------------------------------------------------

    /** The job the caller works in here, doctor first. The token's role is not enough: the grant must still be active. */
    private StaffType requireCareGrant() {
        for (StaffType job : List.of(StaffType.DOCTOR, StaffType.NURSE)) {
            if (grants.active(job).isPresent()) {
                return job;
            }
        }
        throw new DomainException(DomainError.CARE_GRANT_REQUIRED);
    }

    /** The file, once nobody else can change this clinic's lists or links: read before the lock, it could be old. */
    private Patient lockForNewLine(long patientId) {
        fileNumbers.lock(CurrentStaff.clinicId());
        Patient file = find(patientId);
        if (file.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        rejectOwnFile(file);
        return file;
    }

    private Patient find(long patientId) {
        CurrentStaff.clinicId();
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /** ALG-9, as for visits. */
    private void rejectOwnFile(Patient file) {
        if (Objects.equals(files.personOf(file), CurrentStaff.caller().personId())) {
            throw new DomainException(DomainError.SELF_ALLERGY);
        }
    }

    /** The same allergy in other capitals, spaces or Arabic spelling is the same allergy. */
    private void requireNotListed(String substance, List<AllergyRecord> standing) {
        String key = spelling.normalize(substance);
        if (standing.stream().anyMatch(row -> spelling.normalize(row.entry().getSubstance()).equals(key))) {
            throw new DomainException(DomainError.ALLERGY_LISTED);
        }
    }

    private AllergyEntry write(Patient file, AllergyKind kind, String substance, String reaction, StaffType job) {
        return entries.saveAndFlush(new AllergyEntry(file.getId(), kind, substance, reaction,
                CurrentStaff.caller().userId(), job));
    }

    private AllergyPicture<AllergyRecord> picture(List<Patient> together) {
        return AllergyPicture.of(entries.findRecords(together.stream().map(Patient::getId).toList()),
                AllergyRecord.SHAPE);
    }

    /** What the list says now, logged on every file it comes from (ALG-11). */
    private AllergyListResponse answer(Patient file, AuditAction action) {
        List<Patient> together = files.together(file);
        Map<Long, PatientFileRef> emergency = together.stream().skip(1)
                .collect(Collectors.toMap(Patient::getId, f -> new PatientFileRef(f.getId(), f.getFileNo())));
        AllergyListResponse answer = views.response(picture(together), emergency);
        accessLog.recordStaffAccess(action, together.stream().map(Patient::getId).toList());
        return answer;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
