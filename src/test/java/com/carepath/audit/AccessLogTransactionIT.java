package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.TestAuthentication;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;

/**
 * The audit row is written in the audited action's own transaction: it commits
 * with the action, and rolls back with it (Unknown #19, no orphan row). A write
 * that cannot be audited does not happen.
 */
@Import(AccessLogTransactionIT.Probes.class)
class AccessLogTransactionIT extends IntegrationTest {

    /** Stands in for a service: each method is transactional and audited, like the real ones. */
    public static class Inner {

        private final JdbcTemplate jdbc;

        public Inner(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional
        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#patientId")
        public Long view(Long patientId) {
            return patientId;
        }

        @Transactional
        @AuditPatientAccess(action = AuditAction.SEARCH_RESULT_SHOWN, patient = "#result")
        public List<Long> list(List<Long> patientIds) {
            return patientIds;
        }

        @Transactional
        @AuditPatientAccess(action = AuditAction.UPDATE_PATIENT, patient = "#patientId")
        public Long update(Long patientId, String occupation) {
            jdbc.update("UPDATE patient SET occupation = ? WHERE id = ?", occupation, patientId);
            return patientId;
        }

        @Transactional
        @AuditPatientAccess(action = AuditAction.VIEW_PROFILE, patient = "#patientId")
        public Long failing(Long patientId) {
            throw new IllegalStateException("boom");
        }
    }

    /** An outer transaction that fails after the audited call returned. */
    public static class Outer {

        private final Inner inner;

        public Outer(Inner inner) {
            this.inner = inner;
        }

        @Transactional
        public void viewThenFail(Long patientId) {
            inner.view(patientId);
            throw new IllegalStateException("after the audited call");
        }
    }

    @TestConfiguration
    static class Probes {

        @Bean
        Inner auditProbeInner(JdbcTemplate jdbc) {
            return new Inner(jdbc);
        }

        @Bean
        Outer auditProbeOuter(Inner inner) {
            return new Outer(inner);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Inner inner;

    @Autowired
    Outer outer;

    @Autowired
    AccessLogWriter writer;

    private long facilityId;
    private long personId;
    private long patientId;

    @BeforeEach
    void setUp() {
        facilityId = facility();
        personId = person();
        patientId = patient(facilityId, personId, 1);
        SecurityContextHolder.getContext().setAuthentication(
                TestAuthentication.staffAuthentication(501L, 601L, facilityId, StaffType.DOCTOR, StaffType.NURSE));
    }

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rowCommitsWithTheAction() {
        inner.view(patientId);

        List<Map<String, Object>> rows = rows(patientId);
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("action")).isEqualTo("VIEW_PROFILE");
        assertThat(row.get("actor_type")).isEqualTo("STAFF");
        assertThat(((Number) row.get("facility_id")).longValue()).isEqualTo(facilityId);
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(501L);
        assertThat(((Number) row.get("person_id")).longValue()).isEqualTo(personId);
        assertThat(row.get("actor_staff_types")).isEqualTo("DOCTOR,NURSE");
        assertThat(row.get("timestamp")).isNotNull();
    }

    @Test
    void rowRollsBackWithTheAction() {
        assertThatThrownBy(() -> outer.viewThenFail(patientId)).hasMessage("after the audited call");
        assertThat(rows(patientId)).isEmpty();
    }

    @Test
    void failedAuditWriteFailsTheAction() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> inner.update(patientId, "teacher")).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("SELECT occupation FROM patient WHERE id = ?", String.class, patientId))
                .isNull();
        assertThat(rows(patientId)).isEmpty();
    }

    @Test
    void patientOfAnotherClinic_failsTheAction() {
        long otherPatient = patient(facility(), person(), 1);

        assertThatThrownBy(() -> inner.update(otherPatient, "teacher")).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("SELECT occupation FROM patient WHERE id = ?", String.class, otherPatient))
                .isNull();
        assertThat(rows(otherPatient)).isEmpty();
    }

    @Test
    void exceptionLeavesNoRow() {
        assertThatThrownBy(() -> inner.failing(patientId)).hasMessage("boom");
        assertThat(rows(patientId)).isEmpty();
    }

    @Test
    void collectionResultWritesOneRowPerId() {
        long second = patient(facilityId, person(), 2);

        inner.list(List.of(patientId, second));

        assertThat(rows(patientId)).hasSize(1);
        assertThat(rows(second)).hasSize(1);
        assertThat(rows(second).get(0).get("action")).isEqualTo("SEARCH_RESULT_SHOWN");
    }

    @Test
    void writerOutsideATransaction_isRefused() {
        Collection<Long> ids = List.of(patientId);
        assertThatThrownBy(() -> writer.recordStaffAccess(AuditAction.VIEW_PROFILE, ids))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(rows(patientId)).isEmpty();
    }

    private List<Map<String, Object>> rows(long patient) {
        return jdbc.queryForList("SELECT * FROM access_log WHERE patient_id = ? ORDER BY id", patient);
    }

    private long facility() {
        return jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id",
                Long.class, "Audit clinic " + UUID.randomUUID());
    }

    private long person() {
        return jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
    }

    private long patient(long facility, long person, long fileNo) {
        return jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name,
                                     normalized_full_name, phone)
                VALUES (?, ?, ?, 'NATIONAL_ID', 'Mona Ali', 'مني علي', '01001234567') RETURNING id""",
                Long.class, facility, person, fileNo);
    }
}
