package com.carepath.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Legacy staff login body. Track B (B1) replaces it with an identifier login.
 * {@link #toString()} never prints the password or the email.
 */
public record LoginRequest(
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotBlank(message = "password is required") @Size(max = 200) String password,
        @NotNull(message = "facility_id is required") Long facilityId) {

    @Override
    public String toString() {
        return "LoginRequest[email=[REDACTED], password=[REDACTED], facilityId=" + facilityId + "]";
    }
}
