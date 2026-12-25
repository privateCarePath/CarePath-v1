package com.carepath.service;

import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.domain.PlatformAdminAuditLog;
import com.carepath.repository.PlatformAdminAuditLogRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes {@code platform_admin_audit_log} rows for facility decisions and
 * onboarding.
 *
 * <p><strong>Change from legacy:</strong> legacy wrote decision rows in
 * {@code REQUIRES_NEW}, so a decision that rolled back could still leave its audit
 * row, and vice versa. Here the row joins the caller's transaction
 * ({@code MANDATORY}): the decision and its audit row land together or not at all,
 * which is what "exactly one audit row per decision" needs. A2's login audit,
 * which must survive a refused login, uses {@code REQUIRES_NEW} ({@link #recordSession}); so do
 * sign-out and a detected refresh replay, which name no facility either.
 */
@Component
public class PlatformAdminAuditWriter {

    private static final java.util.Set<PlatformAdminAuditAction> SESSION_ACTIONS = java.util.EnumSet.of(
            PlatformAdminAuditAction.LOGIN_SUCCEEDED, PlatformAdminAuditAction.LOGIN_FAILED,
            PlatformAdminAuditAction.LOGOUT, PlatformAdminAuditAction.REFRESH_REUSE);
    private static final java.util.Set<PlatformAdminAuditAction> LICENCE_ACTIONS = java.util.EnumSet.of(
            PlatformAdminAuditAction.DOCTOR_VERIFY, PlatformAdminAuditAction.DOCTOR_REJECT,
            PlatformAdminAuditAction.DOCTOR_WITHDRAW);

    private final PlatformAdminAuditLogRepository auditLogs;

    public PlatformAdminAuditWriter(PlatformAdminAuditLogRepository auditLogs) {
        this.auditLogs = auditLogs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordDecision(PlatformAdminAuditAction action, long platformAdminId, long facilityId, String reason) {
        if (SESSION_ACTIONS.contains(action) || LICENCE_ACTIONS.contains(action)) {
            throw new IllegalArgumentException("Not a facility decision: " + action);
        }
        auditLogs.save(new PlatformAdminAuditLog(platformAdminId, facilityId, action, reason));
    }

    /** A decision on a doctor's licence request, at the clinic it came from (LIC-13). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLicenceDecision(PlatformAdminAuditAction action, long platformAdminId, long clinicId,
                                      long licenceId, String reason) {
        if (!LICENCE_ACTIONS.contains(action)) {
            throw new IllegalArgumentException("Not a licence decision: " + action);
        }
        auditLogs.save(new PlatformAdminAuditLog(platformAdminId, clinicId, action, reason, licenceId));
    }

    /**
     * A session event: a sign-in outcome (STF-R12), a sign-out or a refresh replay. Its own
     * transaction, so a refused sign-in or refresh still leaves the row.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSession(PlatformAdminAuditAction action, Long platformAdminId, String reason) {
        if (!SESSION_ACTIONS.contains(action)) {
            throw new IllegalArgumentException("Not a session action: " + action);
        }
        auditLogs.save(new PlatformAdminAuditLog(platformAdminId, null, action, reason));
    }
}
