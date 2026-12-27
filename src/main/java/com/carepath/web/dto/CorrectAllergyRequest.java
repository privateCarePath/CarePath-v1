package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/allergies/{id}/correct}: the whole new line, and why. The old line stays among the
 * earlier entries.
 */
public record CorrectAllergyRequest(@NotBlank @Size(max = 200) String substance, @Size(max = 500) String reaction,
                                    @NotBlank @Size(max = 1000) String reason) {

    @Override
    public String toString() {
        return "CorrectAllergyRequest[]";
    }
}
