package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The 409 body of a registration that matches an existing patient: the
 * {@link ErrorResponse} fields plus {@code match} ({@code PATIENT_EXISTS}) or
 * {@code candidates} ({@code POSSIBLE_DUPLICATE}).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DuplicatePatientResponse(
        OffsetDateTime timestamp,
        int status,
        String error,
        String message,
        String code,
        PatientSummary match,
        List<PatientSummary> candidates) {
}
