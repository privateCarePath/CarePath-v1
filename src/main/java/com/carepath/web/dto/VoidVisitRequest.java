package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/visits/{id}/void} (ADMIN): why the visit is
 * retired. The visit is hidden from the history but never deleted.
 */
public record VoidVisitRequest(@NotBlank @Size(max = 1000) String reason) {

    @Override
    public String toString() {
        return "VoidVisitRequest[]";
    }
}
