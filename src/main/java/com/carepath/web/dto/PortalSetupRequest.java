package com.carepath.web.dto;

import com.carepath.web.validation.BcryptPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The one-time token (from the link's fragment) and the patient's chosen sign-in. Never printed. */
public record PortalSetupRequest(
        @NotBlank(message = "token is required") @Size(max = 200) String token,
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotBlank(message = "password is required") @Size(min = 8, max = 72) @BcryptPassword String password) {

    @Override
    public String toString() {
        return "PortalSetupRequest[token=[REDACTED], email=[REDACTED], password=[REDACTED]]";
    }
}
