package com.carepath.web.dto;

import java.time.LocalDate;
import java.util.List;

/** A doctor's day, by number. {@code today} is the clinic's day by the server's clock, which ends at 05:00 in Cairo. */
public record AppointmentDayResponse(LocalDate day, LocalDate today, List<AppointmentResponse> appointments) {
}
