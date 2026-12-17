package com.carepath.web.dto;

import java.util.List;

import jakarta.validation.constraints.Size;

import com.carepath.service.VerificationCheck;

/**
 * {@code POST /api/v1/platform/facilities/{id}/verify}: the checks made. Required (all
 * three) to verify a PENDING clinic; a SUSPENDED one is reinstated with no body.
 */
public record VerifyFacilityRequest(@Size(max = 10) List<VerificationCheck> checks) {
}
