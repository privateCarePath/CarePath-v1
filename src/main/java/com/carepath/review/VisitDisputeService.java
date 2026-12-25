package com.carepath.review;

import java.util.List;
import java.util.Objects;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.Visit;
import com.carepath.web.dto.AnswerDisputeRequest;
import com.carepath.web.dto.DisputeAnswerView;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A doctor or an administrator replies to a patient's report (REV-5, REV-6). */
@Service
public class VisitDisputeService {

    private final VisitRepository visits;
    private final StaffRoleRepository grants;
    private final DoctorGate gate;
    private final DisputeAnswers answers;
    private final AccessLogWriter accessLog;

    public VisitDisputeService(VisitRepository visits, StaffRoleRepository grants, DoctorGate gate, DisputeAnswers answers,
                               AccessLogWriter accessLog) {
        this.visits = visits;
        this.grants = grants;
        this.gate = gate;
        this.answers = answers;
        this.accessLog = accessLog;
    }

    /**
     * Adds a reply to the report on this version, voided or not. An unknown visit, another clinic's and
     * one its patient did not report are the same 404. The audit row is written here, since the answer
     * names no patient.
     */
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    @Transactional
    public DisputeAnswerView reply(long visitId, AnswerDisputeRequest request) {
        CurrentStaff.clinicId();
        Visit visit = visits.findById(visitId)
                .orElseThrow(() -> new DomainException(DomainError.DISPUTE_NOT_FOUND));
        VisitReview report = answers.reportOn(visit.getId())
                .orElseThrow(() -> new DomainException(DomainError.DISPUTE_NOT_FOUND));
        answers.rejectOwnReport(List.of(visit.getId()));
        DisputeAnswerView answer = answers.reply(report, CurrentStaff.caller().userId(), answeringAs(),
                request.body());
        accessLog.recordStaffAccess(AuditAction.CLINIC_ANSWERED_DISPUTE, List.of(visit.getPatientId()));
        return answer;
    }

    /**
     * DOCTOR while the caller's doctor grant is active here and their licence verified (LIC-1), else ADMIN
     * when they are one (LIC-3). A doctor revoked after signing in writes nothing.
     */
    private StaffType answeringAs() {
        AuthenticatedUser caller = CurrentStaff.caller();
        boolean doctor = grants.findByPersonAndClinicAndStatus(caller.personId(), CurrentStaff.clinicId(), "ACTIVE")
                .stream()
                .anyMatch(r -> r.type() == StaffType.DOCTOR && Objects.equals(r.getAppUserId(), caller.userId()));
        if (doctor && gate.isVerified(caller.userId())) {
            return StaffType.DOCTOR;
        }
        if (caller.holds(StaffType.ADMIN)) {
            return StaffType.ADMIN;
        }
        throw new DomainException(doctor ? DomainError.DOCTOR_NOT_VERIFIED : DomainError.DOCTOR_GRANT_REQUIRED);
    }
}
