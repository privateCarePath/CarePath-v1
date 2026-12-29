package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;

import com.carepath.appointment.AppointmentStatus;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.NotNull;

/** Body of {@code POST /api/v1/appointments/{id}/move}: the state the caller saw, and the new place. No time clears it. */
public record MoveAppointmentRequest(@NotNull AppointmentStatus from, @NotNull Long doctorId, @NotNull LocalDate day,
                                     @JsonFormat(pattern = "HH:mm") LocalTime time) {
}
