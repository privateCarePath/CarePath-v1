package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why a licence is rejected, or its verification withdrawn. The doctor reads it. */
public record LicenceReasonRequest(@NotBlank @Size(max = 500) String reason) {

    public LicenceReasonRequest {
        reason = reason == null ? null : reason.trim();
    }
}
