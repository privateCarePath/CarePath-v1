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
 * V14: a patient's review of a visit and the clinic's answers, both append-only. A visit is
 * reviewed once; only a report carries a reason and words, and OTHER needs the words.
 */
class V14VisitReviewsIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private long facility;
    private long doctor;
    private long account;
    private long visit;

    @BeforeEach
    void setUp() {
        facility = jdbc.queryForObject("INSERT INTO facility (name, type) VALUES (?, 'CLINIC') RETURNING id",
                Long.class, "Clinic " + UUID.randomUUID());
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        long patient = jdbc.queryForObject(
                "INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                        + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', "
                        + "'01001234567') RETURNING id", Long.class, facility, person);
        account = jdbc.queryForObject("INSERT INTO patient_account (person_id) VALUES (?) RETURNING id",
                Long.class, person);
        doctor = jdbc.queryForObject(
                "INSERT INTO app_user (facility_id, full_name, email, active) VALUES (?, 'Dr Omar', ?, false) "
                        + "RETURNING id", Long.class, facility, "dr-" + UUID.randomUUID() + "@example.test");
        visit = jdbc.queryForObject(
                "INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis) "
                        + "VALUES (?, ?, ?, now(), 'Flu') RETURNING id", Long.class, facility, patient, doctor);
    }

    @Test
    void aVisitIsReviewedOnce_perPatient() {
        assertThat(review("CONFIRMED", null, null)).isPositive();
        assertThatThrownBy(() -> review("DISPUTED", "I_DID_NOT_ATTEND", null))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("ux_visit_review_visit_account");
    }

    @Test
    void aConfirmationWithAReason_isRefused() {
        refusedReview("CONFIRMED", "I_DID_NOT_ATTEND", null);
        refusedReview("CONFIRMED", null, "Some words");
    }

    @Test
    void aReportWithoutAReason_isRefused() {
        refusedReview("DISPUTED", null, null);
        refusedReview("DISPUTED", null, "Some words");
        refusedReview("DISPUTED", "NO_SUCH_REASON", null);
    }

    @Test
    void otherWithoutWords_isRefused() {
        refusedReview("DISPUTED", "OTHER", null);
        refusedReview("DISPUTED", "OTHER", "  ");
        assertThat(review("DISPUTED", "OTHER", "Wrong date")).isPositive();
    }

    @Test
    void aBlankAnswer_isRefused() {
        long review = review("DISPUTED", "NOT_THIS_DOCTOR", null);
        assertThatThrownBy(() -> answer(review, "   "))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_review_response_body");
    }

    @Test
    void aCorrectionsAnswer_namesTheCorrection() {
        long review = review("DISPUTED", "NOT_THIS_DOCTOR", null);
        assertThat(answer(review, "CORRECTION", visit)).isPositive();
        refusedAnswer(review, "CORRECTION", null);
    }

    @Test
    void anyOtherAnswer_namesNoCorrection() {
        long review = review("DISPUTED", "NOT_THIS_DOCTOR", null);
        refusedAnswer(review, "REPLY", visit);
        refusedAnswer(review, "WITHDRAWAL", visit);
    }

    @Test
    void updateAndDelete_failAtTheDatabase() {
        long review = review("DISPUTED", "ATTENDED_BUT_CONTENT_WRONG", null);
        long answer = answer(review, "We checked the record");
        appendOnly("UPDATE visit_review SET state = state WHERE id = ?", review);
        appendOnly("DELETE FROM visit_review WHERE id = ?", review);
        appendOnly("UPDATE visit_review_response SET body = 'x' WHERE id = ?", answer);
        appendOnly("DELETE FROM visit_review_response WHERE id = ?", answer);
    }

    @Test
    void appRole_canOnlyReadAndInsert() {
        for (String table : new String[] {"visit_review", "visit_review_response"}) {
            assertThat(privilege(table, "SELECT")).as(table).isTrue();
            assertThat(privilege(table, "INSERT")).as(table).isTrue();
            assertThat(privilege(table, "UPDATE")).as(table).isFalse();
            assertThat(privilege(table, "DELETE")).as(table).isFalse();
        }
    }

    private long review(String state, String reason, String detail) {
        return jdbc.queryForObject(
                "INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, dispute_detail, "
                        + "created_by_account_id) VALUES (?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class, facility, visit, state, reason, detail, account);
    }

    private void refusedReview(String state, String reason, String detail) {
        assertThatThrownBy(() -> review(state, reason, detail))
                .as("%s, %s, %s", state, reason, detail)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_review_reason");
    }

    private long answer(long review, String body) {
        return jdbc.queryForObject(
                "INSERT INTO visit_review_response (facility_id, visit_review_id, responding_staff_id, responded_as, "
                        + "kind, body) VALUES (?, ?, ?, 'DOCTOR', 'REPLY', ?) RETURNING id",
                Long.class, facility, review, doctor, body);
    }

    private long answer(long review, String kind, Long correction) {
        return jdbc.queryForObject(
                "INSERT INTO visit_review_response (facility_id, visit_review_id, responding_staff_id, responded_as, "
                        + "kind, body, correction_visit_id) VALUES (?, ?, ?, 'DOCTOR', ?, 'X-ray came back', ?) "
                        + "RETURNING id", Long.class, facility, review, doctor, kind, correction);
    }

    private void refusedAnswer(long review, String kind, Long correction) {
        assertThatThrownBy(() -> answer(review, kind, correction))
                .as("%s, %s", kind, correction)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_visit_review_response_correction");
    }

    private void appendOnly(String sql, long id) {
        assertThatThrownBy(() -> jdbc.update(sql, id))
                .as(sql)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    private boolean privilege(String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class, table, privilege));
    }
}
