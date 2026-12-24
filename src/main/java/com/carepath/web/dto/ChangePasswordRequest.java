package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.carepath.web.validation.BcryptPassword;

/** The password someone has and the one they want. Never printed. */
public record ChangePasswordRequest(
        @NotBlank(message = "current_password is required") @Size(max = 200) String currentPassword,
        @NotBlank(message = "new_password is required") @Size(min = 8, max = 72) @BcryptPassword String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=[REDACTED], newPassword=[REDACTED]]";
    }
}
