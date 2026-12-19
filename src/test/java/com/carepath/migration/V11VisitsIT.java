package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V11: visits and voids, both append-only (VIS-R1, R2, R9). A correction is a new
 * visit row that names the row it corrects and says why; a void is one row per visit.
 */
class V11VisitsIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private long facility;
    private long doctor;
    private long patient;

    @BeforeEach
    void setUp() {
        facility = jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id",
                Long.class, "Clinic " + UUID.randomUUID());
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        patient = jdbc.queryForObject(
                "INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                        + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', "
                        + "'01001234567') RETURNING id", Long.class, facility, person);
        doctor = jdbc.queryForObject(
                "INSERT INTO app_user (facility_id, full_name, email, active) VALUES (?, 'Dr Omar', ?, false) "
                        + "RETURNING id", Long.class, facility, "dr-" + UUID.randomUUID() + "@example.test");
    }

    @Test
    void updateOfAVisit_failsAtTheDatabase() {
        long visit = visit();
        assertThatThrownBy(() -> jdbc.update("UPDATE visit SET notes = 'x' WHERE id = ?", visit))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void deleteOfAVisit_failsAtTheDatabase() {
        long visit = visit();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM visit WHERE id = ?", visit))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void updateOfAVoid_failsAtTheDatabase() {
        long voided = voidOf(visit(), "Wrong patient");
        assertThatThrownBy(() -> jdbc.update("UPDATE voided_visit SET reason = 'x' WHERE id = ?", voided))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void deleteOfAVoid_failsAtTheDatabase() {
        long voided = voidOf(visit(), "Wrong patient");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM voided_visit WHERE id = ?", voided))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void anAmendmentWithoutAReason_isRefused() {
        long original = visit();
        assertThatThrownBy(() -> amendment(original, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_amendment_reason");
    }

    @Test
    void aBlankAmendmentReason_isRefused() {
        long original = visit();
        assertThatThrownBy(() -> amendment(original, "   "))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_amendment_reason_blank");
    }

    @Test
    void aReasonWithoutAnAmendment_isRefused() {
        assertThatThrownBy(() -> amendment(null, "Typo"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_amendment_reason");
    }

    @Test
    void anAmendmentWithAReason_isStored() {
        assertThat(amendment(visit(), "Wrong dose")).isPositive();
    }

    @Test
    void aSecondVoid_isRefused() {
        long visit = visit();
        voidOf(visit, "Wrong patient");
        assertThatThrownBy(() -> voidOf(visit, "Again"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("ux_voided_visit_visit");
    }

    @Test
    void aBlankVoidReason_isRefused() {
        long visit = visit();
        assertThatThrownBy(() -> voidOf(visit, "   "))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_voided_visit_reason");
    }

    @Test
    void aVisitIsPatientVisibleByDefault() {
        long visit = visit();
        assertThat(jdbc.queryForObject("SELECT patient_visible FROM visit WHERE id = ?", Boolean.class, visit))
                .isTrue();
    }

    @Test
    void amendsVisitId_isIndexed() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE tablename = 'visit' AND indexdef LIKE '%(amends_visit_id)%'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void appRole_canOnlyReadAndInsert() {
        for (String table : new String[] {"visit", "voided_visit"}) {
            assertThat(privilege(table, "SELECT")).as(table).isTrue();
            assertThat(privilege(table, "INSERT")).as(table).isTrue();
            assertThat(privilege(table, "UPDATE")).as(table).isFalse();
            assertThat(privilege(table, "DELETE")).as(table).isFalse();
        }
    }

    private long visit() {
        return jdbc.queryForObject(
                "INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis) "
                        + "VALUES (?, ?, ?, now(), 'Flu') RETURNING id", Long.class, facility, patient, doctor);
    }

    private long amendment(Long amends, String reason) {
        return jdbc.queryForObject(
                "INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis, amends_visit_id, "
                        + "amendment_reason) VALUES (?, ?, ?, now(), 'Flu B', ?, ?) RETURNING id",
                Long.class, facility, patient, doctor, amends, reason);
    }

    private long voidOf(long visit, String reason) {
        return jdbc.queryForObject(
                "INSERT INTO voided_visit (facility_id, visit_id, voided_by, reason) VALUES (?, ?, ?, ?) RETURNING id",
                Long.class, facility, visit, doctor, reason);
    }

    private boolean privilege(String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class, table, privilege));
    }
}
