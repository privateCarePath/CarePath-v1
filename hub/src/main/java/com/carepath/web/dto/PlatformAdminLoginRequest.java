package com.carepath.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Platform sign-in. Never printed with its email or password. */
public record PlatformAdminLoginRequest(
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotBlank(message = "password is required") @Size(max = 200) String password) {

    @Override
    public String toString() {
        return "PlatformAdminLoginRequest[email=[REDACTED], password=[REDACTED]]";
    }
}
