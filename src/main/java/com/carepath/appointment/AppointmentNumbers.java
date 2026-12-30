package com.carepath.appointment;

import java.time.LocalDate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hands out the turn numbers of a doctor's day: 1, 2, 3, none given twice (APT-3).
 *
 * <p>The upsert takes the counter row's lock and holds it until the caller's transaction ends, so bookings
 * into one list run one after another. A booking that rolls back returns its number.
 */
@Component
class AppointmentNumbers {

    private final JdbcTemplate jdbc;

    AppointmentNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int next(long facilityId, long doctorId, LocalDate day) {
        Integer next = jdbc.queryForObject("""
                INSERT INTO appointment_counter (facility_id, doctor_id, day, last_number) VALUES (?, ?, ?, 1)
                ON CONFLICT (doctor_id, day) DO UPDATE SET last_number = appointment_counter.last_number + 1
                RETURNING last_number""", Integer.class, facilityId, doctorId, day);
        if (next == null) {
            throw new IllegalStateException("The appointment counter returned no value");
        }
        return next;
    }

    /**
     * Takes the same lock without a new number, so that nobody else is called in this list until the transaction
     * ends. A day without a counter has no list, so there is nothing to lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long facilityId, long doctorId, LocalDate day) {
        jdbc.queryForList("SELECT last_number FROM appointment_counter WHERE facility_id = ? AND doctor_id = ? AND day = ? "
                + "FOR UPDATE", Integer.class, facilityId, doctorId, day);
    }
}
