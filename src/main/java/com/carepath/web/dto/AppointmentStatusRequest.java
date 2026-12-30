package com.carepath.web.dto;

import com.carepath.appointment.AppointmentStatus;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /api/v1/appointments/{id}/status}: the version the caller saw, and the state that follows. When
 * someone without a file arrives, {@code patientId} is the file that was just found or made for them. With the state
 * {@code WAITING} for someone who already waits, it is the right file in place of a wrong one.
 */
public record AppointmentStatusRequest(@NotNull Integer version, @NotNull AppointmentStatus to, Long patientId) {
}
