package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;


import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.NotNull;

/** Body of {@code POST /api/v1/appointments/{id}/move}: the version the caller saw, and the new place. No time clears it. */
public record MoveAppointmentRequest(@NotNull Integer version, @NotNull Long doctorId, @NotNull LocalDate day,
                                     @JsonFormat(pattern = "HH:mm") LocalTime time) {
}
