package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.carepath.web.validation.BcryptPassword;

/** The invite token (from the link's fragment) and the new password. Never printed. */
public record AcceptInviteRequest(
        @NotBlank(message = "token is required") @Size(max = 200) String token,
        @NotBlank(message = "password is required") @Size(min = 8, max = 72) @BcryptPassword String password) {

    @Override
    public String toString() {
        return "AcceptInviteRequest[token=[REDACTED], password=[REDACTED]]";
    }
}
