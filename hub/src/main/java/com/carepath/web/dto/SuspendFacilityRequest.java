package com.carepath.web.dto;

import jakarta.validation.constraints.Size;

/** A suspension's reason is optional and lives only on the audit row. */
public record SuspendFacilityRequest(@Size(max = 2000) String reason) {
}
