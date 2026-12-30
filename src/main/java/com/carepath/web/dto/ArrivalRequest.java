package com.carepath.web.dto;

import jakarta.validation.constraints.NotNull;

/** Body of {@code POST /api/v1/appointments/arrivals}: a patient with a file who is here for this doctor now. */
public record ArrivalRequest(@NotNull Long doctorId, @NotNull Long patientId) {
}
