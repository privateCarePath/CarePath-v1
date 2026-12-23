package com.carepath.web.dto;

import jakarta.validation.constraints.NotNull;

/** {@code POST /api/v1/patients/{id}/link}: the same patient's file that has an ID. */
public record LinkPatientRequest(@NotNull Long mainPatientId) {
}
