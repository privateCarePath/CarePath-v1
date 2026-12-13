package com.carepath.domain;

/**
 * Lifecycle of a {@link StaffRole}. Only {@link #ACTIVE} authorizes.
 *
 * <p>With no approve/reject queue in the Beta (D11): PENDING is an invite not yet
 * accepted, ACTIVE is accepted, and REJECTED means revoked (with a reason).
 */
public enum StaffRoleStatus {
    PENDING,
    ACTIVE,
    REJECTED
}
