package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * The new facility's id and status, plus the first admin's invite link, returned
 * once (D10, D14). Never the admin's email or name.
 */
public record OnboardFacilityResponse(Long facilityId, String verificationStatus, String inviteUrl,
                                      OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "OnboardFacilityResponse[facilityId=" + facilityId + ", inviteUrl=[REDACTED]]";
    }
}
