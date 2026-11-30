package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A revoke always says why (API here, {@code ck_staff_role_rejected_reason} in the schema). Legacy RejectStaffRequest. */
public record RevokeStaffRequest(
        @NotBlank(message = "reason is required") @Size(max = 2000) String reason) {
}
