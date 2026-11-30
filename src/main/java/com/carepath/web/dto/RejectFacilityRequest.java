package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A rejection always says why (API here, {@code ck_facility_rejection_reason} in the schema). */
public record RejectFacilityRequest(
        @NotBlank(message = "reason is required") @Size(max = 2000) String reason) {
}
