package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V7: patients (one per person per clinic, a per-clinic file number), the
 * per-clinic counter, and the append-only access log (AUD-R5).
 */
class V7PatientsAccessLogIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void accessLog_rejectsUpdate() {
        long id = logRow();
        assertThatThrownBy(() -> jdbc.update("UPDATE access_log SET action = 'X' WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void accessLog_rejectsDelete() {
        long id = logRow();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM access_log WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void appRole_cannotUpdateOrDeleteAccessLog() {
        assertThat(privilege("access_log", "SELECT")).isTrue();
        assertThat(privilege("access_log", "INSERT")).isTrue();
        assertThat(privilege("access_log", "UPDATE")).isFalse();
        assertThat(privilege("access_log", "DELETE")).isFalse();
        assertThat(privilege("patient", "UPDATE")).isTrue();
        assertThat(privilege("patient", "DELETE")).isFalse();
        assertThat(privilege("patient_file_counter", "UPDATE")).isTrue();
    }

    @Test
    void patient_samePersonTwiceInOneFacility_violatesUnique() {
        long facility = facility();
        long person = person();
        nationalIdPatient(facility, person, 1);
        assertThatThrownBy(() -> nationalIdPatient(facility, person, 2))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_patient_facility_person");
    }

    @Test
    void patient_samePersonInTwoFacilities_isAllowed() {
        long person = person();
        nationalIdPatient(facility(), person, 1);
        assertThat(nationalIdPatient(facility(), person, 1)).isPositive();
    }

    @Test
    void patient_fileNoUniquePerFacility() {
        long facility = facility();
        nationalIdPatient(facility, person(), 7);
        assertThatThrownBy(() -> nationalIdPatient(facility, person(), 7))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_patient_facility_file_no");
        assertThat(nationalIdPatient(facility(), person(), 7)).isPositive();
    }

    @Test
    void patient_passportRequiresPassportNumber_andNationalIdForbidsIt() {
        long facility = facility();
        assertThatThrownBy(() -> insertPatient(facility, person(), 1, "PASSPORT", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_patient_passport_number");
        assertThatThrownBy(() -> insertPatient(facility, person(), 2, "NATIONAL_ID", "A1234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_patient_passport_number");
        insertPatient(facility, person(), 3, "PASSPORT", "A1234567");
        assertThatThrownBy(() -> insertPatient(facility, person(), 4, "PASSPORT", "A1234567"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_patient_facility_passport");
    }

    @Test
    void trigramIndexExists() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE tablename = 'patient' AND indexdef LIKE '%gin_trgm_ops%'",
                Integer.class)).isEqualTo(1);
    }

    private long logRow() {
        return jdbc.queryForObject(
                "INSERT INTO access_log (facility_id, action) VALUES (1, 'VIEW_PROFILE') RETURNING id", Long.class);
    }

    private boolean privilege(String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class, table, privilege));
    }

    private long facility() {
        return jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id",
                Long.class, "Clinic " + UUID.randomUUID());
    }

    private long person() {
        return jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
    }

    private long nationalIdPatient(long facility, long person, long fileNo) {
        return insertPatient(facility, person, fileNo, "NATIONAL_ID", null);
    }

    private long insertPatient(long facility, long person, long fileNo, String type, String passport) {
        return jdbc.queryForObject(
                "INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, "
                        + "full_name, normalized_full_name, phone) "
                        + "VALUES (?, ?, ?, ?, ?, 'Mona Ali', 'mona ali', '01001234567') RETURNING id",
                Long.class, facility, person, fileNo, type, passport);
    }
}
