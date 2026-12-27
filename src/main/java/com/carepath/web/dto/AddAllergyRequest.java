package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/patients/{patientId}/allergies}: what the patient is allergic to, and what happens. */
public record AddAllergyRequest(@NotBlank @Size(max = 200) String substance, @Size(max = 500) String reaction) {

    @Override
    public String toString() {
        return "AddAllergyRequest[]";
    }
}
