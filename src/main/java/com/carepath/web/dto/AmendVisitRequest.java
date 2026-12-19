package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/visits/{id}/amend}: the corrected diagnosis and
 * notes, and why. The correction is a new visit row; the original is never
 * touched and stays visible.
 */
public record AmendVisitRequest(
        @Size(max = 2000) String diagnosis,
        @Size(max = 10000) String notes,
        @NotBlank @Size(max = 1000) String amendmentReason) {

    @Override
    public String toString() {
        return "AmendVisitRequest[]";
    }
}
