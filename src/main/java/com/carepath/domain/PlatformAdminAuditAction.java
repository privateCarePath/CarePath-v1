package com.carepath.domain;

/**
 * The closed set of actions {@code platform_admin_audit_log} records. ONBOARD is
 * new in A1 (D10); the login actions are written from A2.
 */
public enum PlatformAdminAuditAction {
    ONBOARD,
    VERIFY,
    REJECT,
    SUSPEND,
    REINVITE,
    LOGIN_SUCCEEDED,
    LOGIN_FAILED
}
