package com.carepath.web.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/facilities/search} (public). Every field is optional;
 * the service applies whichever criterion is present in priority order — name,
 * then lat/lng radius, then address text. National IDs and other patient data
 * are never part of this contract.
 */
public record FacilitySearchRequest(
        @Size(max = 200) String name,

        @DecimalMin(value = "-90.0") @DecimalMax(value = "90.0") Double lat,

        @DecimalMin(value = "-180.0") @DecimalMax(value = "180.0") Double lng,

        @Positive Double radiusKm,

        @Size(max = 500) String address) {
}
