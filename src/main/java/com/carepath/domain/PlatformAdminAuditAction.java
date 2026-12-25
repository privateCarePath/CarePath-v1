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
    LOGIN_FAILED,
    /** The operator signed out (disadvantage #6). */
    LOGOUT,
    /** A used refresh token came back: every open token of the operator was revoked. */
    REFRESH_REUSE,
    /** On a doctor's licence request (LIC-13). */
    DOCTOR_VERIFY,
    DOCTOR_REJECT,
    DOCTOR_WITHDRAW
}
