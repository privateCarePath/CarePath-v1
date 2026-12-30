package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V23: every step of an appointment, append-only (QUE-2). */
class V23AppointmentEventsIT extends IntegrationTest {

    private static final String DAY = "2026-12-29";

    @Autowired
    JdbcTemplate jdbc;

    private long clinic;
    private long doctor;
    private long patient;
    private long appointment;

    @BeforeEach
    void setUp() {
        clinic = clinic();
        doctor = doctor(clinic);
        patient = patient(clinic);
        appointment = appointment(clinic, doctor, patient);
    }

    @Test
    void rowsCantBeChangedOrDeleted() {
        event(clinic, appointment, doctor, null, "BOOKED", null);
        assertThatThrownBy(() -> jdbc.update("UPDATE appointment_event SET created_at = now() WHERE facility_id = ?", clinic))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM appointment_event WHERE facility_id = ?", clinic))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThat(privilege("appointment_event", "SELECT")).isTrue();
        assertThat(privilege("appointment_event", "INSERT")).isTrue();
        assertThat(privilege("appointment_event", "UPDATE")).isFalse();
        assertThat(privilege("appointment_event", "DELETE")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEFT", "CALLED", ""})
    void onlyKnownStates(String status) {
        refused("ck_appointment_event_to", () -> event(clinic, appointment, doctor, "WAITING", status, null));
        refused("ck_appointment_event_from", () -> event(clinic, appointment, doctor, status, "WAITING", null));
    }

    @Test
    void aVisitClosesOneTurn_andOnlyDoneNamesOne() {
        long visit = visit(clinic, doctor, patient);
        refused("ck_appointment_event_visit", () -> event(clinic, appointment, doctor, "WAITING", "WITH_DOCTOR", visit));
        event(clinic, appointment, doctor, "WITH_DOCTOR", "DONE", visit);
        refused("ux_appointment_event_visit", () -> event(clinic, appointment, doctor, "DONE", "DONE", visit));
    }

    @Test
    void anotherClinicsAppointmentDoctorOrVisit_isRefused() {
        long other = clinic();
        long theirDoctor = doctor(other);
        long theirPatient = patient(other);
        long theirs = appointment(other, theirDoctor, theirPatient);
        refused("fk_appointment_event_appointment", () -> event(clinic, theirs, doctor, null, "BOOKED", null));
        refused("fk_appointment_event_doctor", () -> event(clinic, appointment, theirDoctor, null, "BOOKED", null));
        refused("fk_appointment_event_visit", () -> event(clinic, appointment, doctor, "WITH_DOCTOR", "DONE",
                visit(other, theirDoctor, theirPatient)));
    }

    // ------------------------------------------------------------------

    private static void refused(String constraint, ThrowingCallable insert) {
        assertThatThrownBy(insert).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private void event(long facility, long appointmentId, long doctorId, String from, String to, Long visit) {
        jdbc.update("INSERT INTO appointment_event (facility_id, appointment_id, from_status, to_status, doctor_id, day, "
                + "number, visit_id, by_user) VALUES (?, ?, ?, ?, ?, '" + DAY + "', 1, ?, ?)", facility, appointmentId, from, to,
                doctorId, visit, doctor);
    }

    private long appointment(long facility, long doctorId, long patientId) {
        return jdbc.queryForObject("INSERT INTO appointment (facility_id, doctor_id, day, number, patient_id, booked_by, "
                + "updated_by) VALUES (?, ?, '" + DAY + "', 1, ?, ?, ?) RETURNING id", Long.class, facility, doctorId, patientId,
                doctorId, doctorId);
    }

    private long visit(long facility, long doctorId, long patientId) {
        return jdbc.queryForObject("INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis) "
                + "VALUES (?, ?, ?, now(), 'Flu') RETURNING id", Long.class, facility, patientId, doctorId);
    }

    private long clinic() {
        return jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id", Long.class,
                "Clinic " + UUID.randomUUID());
    }

    private long doctor(long facility) {
        return jdbc.queryForObject("INSERT INTO app_user (facility_id, full_name, email, active) "
                + "VALUES (?, 'Dr. Mona', ?, false) RETURNING id", Long.class, facility, "d-" + UUID.randomUUID() + "@example.test");
    }

    private long patient(long facility) {
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        return jdbc.queryForObject("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', '01001234567') "
                + "RETURNING id", Long.class, facility, person);
    }

    private boolean privilege(String table, String what) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class,
                table, what));
    }
}
