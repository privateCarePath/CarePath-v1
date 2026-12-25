package com.carepath.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The clinic and the email to send a reset link to. {@link #toString()} never prints the email. */
public record ForgotPasswordRequest(
        @NotNull(message = "facility_id is required") Long facilityId,
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email) {

    @Override
    public String toString() {
        return "ForgotPasswordRequest[facilityId=" + facilityId + ", email=[REDACTED]]";
    }
}
