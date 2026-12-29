package com.carepath.web.dto;

import com.carepath.appointment.AppointmentStatus;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /api/v1/appointments/{id}/status}: the state the caller saw, and the one that follows. When
 * someone without a file arrives, {@code patientId} is the file that was just found or made for them.
 */
public record AppointmentStatusRequest(@NotNull AppointmentStatus from, @NotNull AppointmentStatus to, Long patientId) {
}
