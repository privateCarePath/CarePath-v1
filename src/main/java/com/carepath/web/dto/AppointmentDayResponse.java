package com.carepath.web.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * A doctor's day, by number. {@code today} is the clinic's day by the server's clock, which ends at 05:00 in Cairo.
 * {@code next} is the id of the line that "Next" would call; none on another day, or while nobody waits.
 */
public record AppointmentDayResponse(LocalDate day, LocalDate today, Long next, List<AppointmentResponse> appointments) {
}
