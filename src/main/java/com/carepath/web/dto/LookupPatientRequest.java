package com.carepath.web.dto;

import com.carepath.patient.PatientInput;

import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/patients/lookup}: in a body, never a URL, so the number reaches no access log. */
public record LookupPatientRequest(@NotBlank String nationalId) {

    public LookupPatientRequest {
        nationalId = PatientInput.number(nationalId);
    }

    @Override
    public String toString() {
        return "LookupPatientRequest[redacted]";
    }
}
