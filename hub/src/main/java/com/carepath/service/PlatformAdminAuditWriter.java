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
 * which must survive a refused login, uses {@code REQUIRES_NEW} ({@link #recordLogin}).
 */
@Component
public class PlatformAdminAuditWriter {

    private final PlatformAdminAuditLogRepository auditLogs;

    public PlatformAdminAuditWriter(PlatformAdminAuditLogRepository auditLogs) {
        this.auditLogs = auditLogs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordDecision(PlatformAdminAuditAction action, long platformAdminId, long facilityId, String reason) {
        if (action == PlatformAdminAuditAction.LOGIN_SUCCEEDED || action == PlatformAdminAuditAction.LOGIN_FAILED) {
            throw new IllegalArgumentException("Not a facility decision: " + action);
        }
        auditLogs.save(new PlatformAdminAuditLog(platformAdminId, facilityId, action, reason));
    }

    /** A sign-in outcome (STF-R12). Its own transaction, so a refused sign-in still leaves the row. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLogin(PlatformAdminAuditAction action, Long platformAdminId, String reason) {
        if (action != PlatformAdminAuditAction.LOGIN_SUCCEEDED && action != PlatformAdminAuditAction.LOGIN_FAILED) {
            throw new IllegalArgumentException("Not a sign-in action: " + action);
        }
        auditLogs.save(new PlatformAdminAuditLog(platformAdminId, null, action, reason));
    }
}
