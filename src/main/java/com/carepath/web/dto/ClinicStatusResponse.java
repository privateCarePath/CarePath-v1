package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** {@code GET /api/v1/clinic/status}: where the caller's clinic stands with the platform review. */
public record ClinicStatusResponse(String verificationStatus, OffsetDateTime createdAt) {
}
