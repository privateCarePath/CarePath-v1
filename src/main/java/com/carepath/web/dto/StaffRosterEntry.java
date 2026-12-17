package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** One ACTIVE grant on the clinic roster. Legacy shape; joinedAt is the grant's creation (no approvals, D11). */
public record StaffRosterEntry(
        Long staffRoleId,
        Long userId,
        Long personId,
        String fullName,
        String staffType,
        String specialty,
        String jobTitle,
        OffsetDateTime joinedAt) {
}
