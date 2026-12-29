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

/** V22: what the database itself holds about appointments (APT-3, 5, 9, 10). */
class V22AppointmentsIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private long clinic;
    private long doctor;
    private long patient;
    private int number;

    @BeforeEach
    void setUp() {
        clinic = clinic();
        doctor = doctor(clinic);
        patient = patient(clinic);
        number = 0;
    }

    @Test
    void aRowIsNeverDeleted() {
        long id = byName("BOOKED");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM appointment WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("never deleted");
        for (String table : new String[] {"appointment", "appointment_counter"}) {
            for (String allowed : new String[] {"SELECT", "INSERT", "UPDATE"}) {
                assertThat(privilege(table, allowed)).as(table + " " + allowed).isTrue();
            }
            assertThat(privilege(table, "DELETE")).as(table).isFalse();
        }
    }

    @Test
    void eitherAFile_orANameAndAMobile() {
        assertThat(byName("BOOKED")).isPositive();
        assertThat(byFile("BOOKED")).isPositive();
        refused("ck_appointment_who", () -> row(clinic, doctor, ++number, null, null, null, "BOOKED"));
        refused("ck_appointment_who", () -> row(clinic, doctor, ++number, null, "Omar Adel", null, "BOOKED"));
        refused("ck_appointment_who", () -> row(clinic, doctor, ++number, null, null, "01001234567", "BOOKED"));
        refused("ck_appointment_who", () -> row(clinic, doctor, ++number, patient, "Omar Adel", null, "BOOKED"));
        refused("ck_appointment_who", () -> row(clinic, doctor, ++number, patient, null, "01001234567", "BOOKED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAITING", "WITH_DOCTOR", "DONE"})
    void whoeverIsHere_hasAFile(String status) {
        refused("ck_appointment_arrived", () -> byName(status));
        assertThat(byFile(status)).isPositive();
    }

    @Test
    void onlyKnownStates_andANumberFromOne() {
        refused("ck_appointment_status", () -> byName("LATE"));
        refused("ck_appointment_number", () -> row(clinic, doctor, 0, patient, null, null, "BOOKED"));
    }

    @Test
    void aNumberIsGivenOnce_alsoAfterACancellation() {
        row(clinic, doctor, 1, null, "Omar Adel", "01001234567", "CANCELLED");
        refused("ux_appointment_number", () -> row(clinic, doctor, 1, patient, null, null, "BOOKED"));
        assertThat(row(clinic, doctor(clinic), 1, patient, null, null, "BOOKED")).as("another doctor's").isPositive();
    }

    @Test
    void aPatientHasOneOpenRowForADoctorAndDay() {
        for (String closed : new String[] {"CANCELLED", "NO_SHOW", "DONE"}) {
            byFile(closed);
        }
        byFile("WAITING");
        refused("ux_appointment_open_patient", () -> byFile("BOOKED"));
        refused("ux_appointment_open_patient", () -> byFile("WITH_DOCTOR"));
    }

    @Test
    void anotherClinicsDoctorOrPatient_isRefused() {
        long other = clinic();
        refused("fk_appointment_doctor", () -> row(clinic, doctor(other), ++number, patient, null, null, "BOOKED"));
        refused("fk_appointment_patient", () -> row(clinic, doctor, ++number, patient(other), null, null, "BOOKED"));
        refused("fk_appointment_counter_doctor", () -> jdbc.update("INSERT INTO appointment_counter "
                + "(facility_id, doctor_id, day, last_number) VALUES (?, ?, '2026-12-29', 1)", clinic, doctor(other)));
    }

    // ------------------------------------------------------------------

    private static void refused(String constraint, ThrowingCallable insert) {
        assertThatThrownBy(insert).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private long byName(String status) {
        return row(clinic, doctor, ++number, null, "Omar Adel", "01001234567", status);
    }

    private long byFile(String status) {
        return row(clinic, doctor, ++number, patient, null, null, status);
    }

    private long row(long facility, long doctorId, int turn, Long patientId, String name, String phone, String status) {
        return jdbc.queryForObject("INSERT INTO appointment (facility_id, doctor_id, day, number, patient_id, full_name, "
                + "phone, status, booked_by, updated_by) VALUES (?, ?, '2026-12-29', ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class, facility, doctorId, turn, patientId, name, phone, status, doctor, doctor);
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
