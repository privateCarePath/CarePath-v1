package com.carepath.visit;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.appointment.AppointmentVisits;
import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.audit.AuditPatientAccess;
import com.carepath.domain.AppUser;
import com.carepath.domain.Department;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.patient.Patient;
import com.carepath.patient.PatientFiles;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DepartmentRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.repository.VoidedVisitRepository;
import com.carepath.review.DisputeAnswers;
import com.carepath.security.AuthenticatedUser;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.web.dto.AmendVisitRequest;
import com.carepath.web.dto.PatientFileRef;
import com.carepath.web.dto.RecordVisitRequest;
import com.carepath.web.dto.VisitResponse;
import com.carepath.web.dto.VisitVoidView;
import com.carepath.web.dto.VoidVisitRequest;
import com.carepath.web.dto.VoidedVisitResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Visits at the bound clinic (A5, ported from the legacy {@code VisitService}).
 *
 * <p>Visits are append-only: recording inserts a row, a correction inserts
 * another row that names the first, and a void inserts a {@code voided_visit}
 * row. Nothing here updates or deletes a visit.
 *
 * <p>There is no capacity check on the patient (legacy VIS-R13, D3): v1 has no
 * capacity column, and an ID of anyone under 21 is refused. Only a file without an
 * ID can be a minor's, and nobody can know that yet (EMG-5).
 */
@Service
public class VisitService {

    /** How far ahead of the server's clock a visit may be dated: clock drift, not intent. */
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);

    private final VisitRepository visits;
    private final VoidedVisitRepository voids;
    private final PatientRepository patients;
    private final PatientFiles files;
    private final AppUserRepository users;
    private final DepartmentRepository departments;
    private final StaffRoleRepository grants;
    private final DoctorGate gate;
    private final DisputeAnswers disputes;
    private final AccessLogWriter accessLog;
    private final AppointmentVisits appointments;
    private final Clock clock;

    @Autowired
    public VisitService(VisitRepository visits, VoidedVisitRepository voids, PatientRepository patients,
                        PatientFiles files, AppUserRepository users, DepartmentRepository departments, StaffRoleRepository grants,
                        DoctorGate gate, DisputeAnswers disputes, AccessLogWriter accessLog,
                        AppointmentVisits appointments) {
        this(visits, voids, patients, files, users, departments, grants, gate, disputes, accessLog, appointments,
                Clock.systemUTC());
    }

    VisitService(VisitRepository visits, VoidedVisitRepository voids, PatientRepository patients,
                 PatientFiles files, AppUserRepository users, DepartmentRepository departments, StaffRoleRepository grants,
                 DoctorGate gate, DisputeAnswers disputes, AccessLogWriter accessLog, AppointmentVisits appointments,
                 Clock clock) {
        this.visits = visits;
        this.voids = voids;
        this.patients = patients;
        this.files = files;
        this.users = users;
        this.departments = departments;
        this.grants = grants;
        this.gate = gate;
        this.disputes = disputes;
        this.accessLog = accessLog;
        this.appointments = appointments;
        this.clock = clock;
    }

    /**
     * Records a visit for a patient of the bound clinic (VIS-R3 to R6). The doctor
     * is the caller; a file linked to another takes no new visit (EMG-12). The department comes from the doctor's record and the
     * specialty from the doctor's grant, snapshotted now.
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.CREATE_VISIT, patient = "#result.patientId()")
    public VisitResponse create(long patientId, RecordVisitRequest request) {
        Patient patient = requirePatient(patientId);
        Doctor doctor = currentDoctor();
        if (patient.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        rejectSelfVisit(patient, doctor);

        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime at = request.visitDatetime() == null ? now : request.visitDatetime();
        if (at.isAfter(now.plus(FUTURE_TOLERANCE))) {
            throw new DomainException(DomainError.VISIT_IN_FUTURE);
        }
        String diagnosis = trimToNull(request.diagnosis());
        String notes = trimToNull(request.notes());
        requireContent(diagnosis, notes);

        Visit visit = doctor.stamp(new Visit());
        visit.setPatientId(patient.getId());
        visit.setVisitDatetime(at);
        visit.setDiagnosis(diagnosis);
        visit.setNotes(notes);
        visit.setPatientVisible(request.patientVisible() == null || request.patientVisible());
        Visit saved = visits.saveAndFlush(visit);
        appointments.recorded(patient, doctor.user().getId(), at, saved.getId());
        return VisitViews.response(saved, List.of(), names(List.of(saved)));
    }

    /**
     * A patient's visits, newest first, each with its corrections nested (oldest
     * first), and each version with the patient's review of it. Voided visits are
     * left out (VIS-R8, R10), unless the patient reported them: those stay, marked
     * as voided (REV-8). The visits of the files linked to this one are among them, each
     * marked with its file (EMG-4). Doctors only: an admin has no clinical read (SEC-R5).
     * One access-log row per file and read, even when empty.
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional
    public List<VisitResponse> history(long patientId) {
        requirePatient(patientId);
        Map<Long, PatientFileRef> linked = files.linkedTo(patientId).stream()
                .collect(Collectors.toMap(Patient::getId, file -> new PatientFileRef(file.getId(), file.getFileNo())));
        Set<Long> read = new HashSet<>(linked.keySet());
        read.add(patientId);
        List<Visit> rows = visits.findVisitHistory(read);
        accessLog.recordStaffAccess(AuditAction.VIEW_VISIT_HISTORY, read);
        VisitViews.Names names = names(rows);
        VisitViews.Marks marks = marks(rows, linked);
        return VisitNesting.nest(rows, VisitViews.SHAPE, (visit, corrections) -> VisitViews.response(visit,
                corrections.stream().map(v -> VisitViews.amendment(v, names, marks)).toList(), names, marks));
    }

    /**
     * Corrects a visit by appending a new row that names it (VIS-R7). The new row
     * keeps the original's patient, date and visibility; the original is never
     * touched. A voided visit cannot be corrected: its correction would show in
     * the history as if the visit still stood. The correction answers the visit's
     * open reports (REV-5).
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.AMEND_VISIT, patient = "#result.patientId()")
    public VisitResponse amend(long visitId, AmendVisitRequest request) {
        CurrentStaff.clinicId();
        Visit original = visits.findById(visitId)
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
        Doctor doctor = currentDoctor();
        rejectSelfVisit(requirePatient(original.getPatientId()), doctor);
        if (voids.existsByVisitId(original.getId())) {
            throw new DomainException(DomainError.VISIT_VOIDED);
        }
        String diagnosis = trimToNull(request.diagnosis());
        String notes = trimToNull(request.notes());
        requireContent(diagnosis, notes);

        Visit correction = doctor.stamp(new Visit());
        correction.setPatientId(original.getPatientId());
        correction.setVisitDatetime(original.getVisitDatetime());
        correction.setPatientVisible(original.isPatientVisible());
        correction.setDiagnosis(diagnosis);
        correction.setNotes(notes);
        correction.setAmendsVisitId(original.getId());
        correction.setAmendmentReason(request.amendmentReason().trim());
        Visit saved = visits.saveAndFlush(correction);
        disputes.onCorrection(original, saved);
        return VisitViews.response(saved, List.of(), names(List.of(saved)));
    }

    /**
     * Voids a visit: one {@code voided_visit} row, the visit row untouched
     * (VIS-R9). A visit is voided at most once; a second void, including the
     * loser of two at the same moment, is {@code VISIT_ALREADY_VOIDED}. A void of
     * a reported version answers the report, and is never the reporter's own
     * (REV-5, REV-6).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    @AuditPatientAccess(action = AuditAction.VOID_VISIT, patient = "#result.patientId()")
    public VoidedVisitResponse voidVisit(long visitId, VoidVisitRequest request) {
        CurrentStaff.clinicId();
        Visit visit = visits.findById(visitId)
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
        if (voids.existsByVisitId(visit.getId())) {
            throw new DomainException(DomainError.VISIT_ALREADY_VOIDED);
        }
        disputes.rejectOwnReport(List.of(visit.getId()));
        VoidedVisit saved = retire(visit.getId(), request.reason());
        return new VoidedVisitResponse(visit.getId(), visit.getPatientId(), saved.getReason(), saved.getVoidedBy(),
                saved.getCreatedAt(), liveCorrectionIds(visit.getId()));
    }

    /**
     * Withdraws the visit whose version {@code visitId} the patient reported (REV-7): voids every
     * version of it that still stands, all or none, and so answers each of their reports. A version
     * its patient did not report is the same 404 as an unknown one. Of two at the same moment one wins.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void withdraw(long visitId, VoidVisitRequest request) {
        CurrentStaff.clinicId();
        Visit reported = visits.findById(visitId)
                .filter(visit -> disputes.reportOn(visit.getId()).isPresent())
                .orElseThrow(() -> new DomainException(DomainError.DISPUTE_NOT_FOUND));
        // Read once: with a check of its own first, a withdrawal that commits in between would leave
        // nothing to void, and this one would pass for done.
        Set<Long> family = VisitVersions.family(visits, reported);
        List<Long> standing = standing(family);
        if (!standing.contains(reported.getId())) {
            throw new DomainException(DomainError.VISIT_ALREADY_VOIDED);
        }
        disputes.rejectOwnReport(family);
        // In id order, so that two withdrawals wait for each other instead of deadlocking.
        standing.forEach(id -> retire(id, request.reason()));
        accessLog.recordStaffAccess(AuditAction.VOID_VISIT, List.of(reported.getPatientId()));
    }

    /** Voids one version and answers its report, if it has one. The loser of a race is refused. */
    private VoidedVisit retire(long visitId, String reason) {
        VoidedVisit saved;
        try {
            saved = voids.saveAndFlush(new VoidedVisit(visitId, CurrentStaff.caller().userId(), reason));
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("ux_voided_visit_visit")) {
                throw new DomainException(DomainError.VISIT_ALREADY_VOIDED);
            }
            throw e;
        }
        disputes.onVoid(visitId, saved.getVoidedBy(), saved.getReason());
        return saved;
    }

    /** Every correction of this visit, at any depth, that is not voided, in id order. */
    private List<Long> liveCorrectionIds(long visitId) {
        return standing(VisitVersions.corrections(visits, visitId));
    }

    /** Those of these versions that are not voided, in the same order. */
    private List<Long> standing(Set<Long> all) {
        if (all.isEmpty()) {
            return List.of();
        }
        Set<Long> voided = new HashSet<>();
        for (VoidedVisit v : voids.findByVisitIdIn(all)) {
            voided.add(v.getVisitId());
        }
        return all.stream().filter(id -> !voided.contains(id)).toList();
    }

    // ------------------------------------------------------------------

    private Patient requirePatient(long patientId) {
        CurrentStaff.clinicId();
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }

    /**
     * The caller as a doctor of the bound clinic. The token's DOCTOR role is not
     * enough: the grant must still be ACTIVE here, so a doctor revoked after
     * signing in writes nothing. Their licence must be verified too (LIC-1).
     */
    private Doctor currentDoctor() {
        long clinicId = CurrentStaff.clinicId();
        AuthenticatedUser caller = CurrentStaff.caller();
        StaffRole grant = grants.findByPersonAndClinicAndStatus(caller.personId(), clinicId, "ACTIVE").stream()
                .filter(r -> r.type() == StaffType.DOCTOR && Objects.equals(r.getAppUserId(), caller.userId()))
                .findFirst()
                .orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        AppUser user = users.findById(caller.userId())
                .orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        gate.requireVerified(caller.userId());
        return new Doctor(user, grant.getSpecialty());
    }

    /** VIS-R5: a doctor never writes about their own person, a correction and a linked file (EMG-14) included. */
    private void rejectSelfVisit(Patient patient, Doctor doctor) {
        if (Objects.equals(files.personOf(patient), doctor.user().getPersonId())) {
            throw new DomainException(DomainError.SELF_VISIT);
        }
    }

    private static void requireContent(String diagnosis, String notes) {
        if (diagnosis == null && notes == null) {
            throw new DomainException(DomainError.VISIT_EMPTY);
        }
    }

    /** Doctor and department names for these visits, one query each. */
    VisitViews.Names names(Collection<Visit> rows) {
        Map<Long, AppUser> doctors = users.findAllById(
                        rows.stream().map(Visit::getDoctorId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(AppUser::getId, Function.identity()));
        Map<Long, Department> depts = departments.findAllById(
                        rows.stream().map(Visit::getDepartmentId).filter(Objects::nonNull)
                                .collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Department::getId, Function.identity()));
        return new VisitViews.Names(doctors, depts);
    }

    /** The reviews and voids of these visits: reviews, answers and voids in one query each. */
    private VisitViews.Marks marks(Collection<Visit> rows, Map<Long, PatientFileRef> linked) {
        List<Long> ids = rows.stream().map(Visit::getId).toList();
        Map<Long, VisitVoidView> voided = voids.findByVisitIdIn(ids).stream()
                .collect(Collectors.toMap(VoidedVisit::getVisitId,
                        v -> new VisitVoidView(v.getReason(), v.getCreatedAt())));
        return new VisitViews.Marks(disputes.reviewsOf(ids), voided, linked);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** The calling doctor: their credential and their grant's specialty. */
    private record Doctor(AppUser user, String specialty) {

        Visit stamp(Visit visit) {
            visit.setDoctorId(user.getId());
            visit.setDepartmentId(user.getDepartmentId());
            visit.setDoctorSpecialtySnapshot(specialty);
            return visit;
        }
    }
}
