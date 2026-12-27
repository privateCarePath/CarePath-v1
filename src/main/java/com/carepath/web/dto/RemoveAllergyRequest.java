package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/allergies/{id}/remove}: why the line no longer counts. */
public record RemoveAllergyRequest(@NotBlank @Size(max = 1000) String reason) {

    @Override
    public String toString() {
        return "RemoveAllergyRequest[]";
    }
}
