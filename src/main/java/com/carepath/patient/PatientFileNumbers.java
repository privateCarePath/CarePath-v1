package com.carepath.patient;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hands out a clinic's next file number: 1, 2, 3, never reused.
 *
 * <p>The upsert takes the clinic's counter row lock and holds it until the caller's
 * transaction ends. Registration calls this first, so registrations at one clinic
 * run one after another: the second of two desks registering the same person waits,
 * then finds the first one's patient and gets {@code PATIENT_EXISTS}, not a
 * unique-constraint failure. A registration that rolls back returns its number.
 */
@Component
public class PatientFileNumbers {

    private final JdbcTemplate jdbc;

    public PatientFileNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long facilityId) {
        Long next = jdbc.queryForObject("""
                INSERT INTO patient_file_counter (facility_id, last_file_no) VALUES (?, 1)
                ON CONFLICT (facility_id) DO UPDATE SET last_file_no = patient_file_counter.last_file_no + 1
                RETURNING last_file_no""", Long.class, facilityId);
        if (next == null) {
            throw new IllegalStateException("The file-number counter returned no value");
        }
        return next;
    }

    /**
     * Takes the same lock without a new number, for an ID or a link given to an existing file. A clinic
     * with no counter has no files, so there is nothing to lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long facilityId) {
        jdbc.queryForList("SELECT last_file_no FROM patient_file_counter WHERE facility_id = ? FOR UPDATE",
                Long.class, facilityId);
    }
}
