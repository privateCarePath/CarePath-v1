package com.carepath.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** The six digits from the email. Never printed. */
public record ConfirmEmailRequest(
        @NotNull(message = "code is required") @Pattern(regexp = "[0-9]{6}", message = "code is six digits") String code) {

    @Override
    public String toString() {
        return "ConfirmEmailRequest[code=[REDACTED]]";
    }
}
