package com.carepath.web.dto;

/** A doctor whose list the caller may open. Not {@code active}: they left, and patients are still on their list. */
public record AppointmentDoctorResponse(long id, String name, String specialty, boolean active) {
}
