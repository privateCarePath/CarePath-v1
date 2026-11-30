package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * A staff member's professional profile within the caller's clinic. Legacy shape
 * minus the doctor-credential status (A10) and the authored visits, whose
 * own-patient and diagnosis exclusions (STF-R8) arrive with visits in A5.
 */
public record StaffProfileResponse(
        Long staffRoleId,
        Long personId,
        String fullName,
        String staffType,
        String specialty,
        String jobTitle,
        String status,
        OffsetDateTime joinedAt) {
}
