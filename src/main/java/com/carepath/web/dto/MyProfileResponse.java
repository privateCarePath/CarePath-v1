package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The caller's own account at this clinic (STP-1). {@code passwordLinkBy} is the name of the administrator
 * whose link last changed the password (STP-6), left out when it was the caller or a first password.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyProfileResponse(String fullName,
                                String email,
                                String clinicName,
                                List<StaffMemberResponse.Role> roles,
                                OffsetDateTime passwordChangedAt,
                                String passwordLinkBy) {

    @Override
    public String toString() {
        return "MyProfileResponse[REDACTED]";
    }
}
