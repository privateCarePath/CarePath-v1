package com.carepath.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The one-time token (from the link's fragment) and the sign-in the patient already has. Never printed. */
public record PortalLinkRequest(
        @NotBlank(message = "token is required") @Size(max = 200) String token,
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotBlank(message = "password is required") @Size(max = 200) String password) {

    @Override
    public String toString() {
        return "PortalLinkRequest[token=[REDACTED], email=[REDACTED], password=[REDACTED]]";
    }
}
