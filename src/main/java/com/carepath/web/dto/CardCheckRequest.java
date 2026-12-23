package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/patients/{id}/portal-access/card-check}: the number on the card, in a body so it
 * reaches no access log.
 */
public record CardCheckRequest(@NotBlank @Size(max = 20) String nationalId) {

    public CardCheckRequest {
        nationalId = PatientInput.number(nationalId);
    }

    @Override
    public String toString() {
        return "CardCheckRequest[nationalId=[REDACTED]]";
    }
}
