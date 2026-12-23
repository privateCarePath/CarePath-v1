package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V13: an access-log row says which portal account read a file (POR-11), and portal access given
 * while the desk still saw the link ends.
 */
class V13PortalVisitsIT extends IntegrationTest {

    private static final String LOG = "INSERT INTO access_log (facility_id, actor_type, patient_account_id, patient_id, "
            + "person_id, action) VALUES (1, ?, ?, 1, 1, 'PORTAL_VIEW_HISTORY')";

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.datasource.username}")
    String username;
    @Value("${spring.datasource.password}")
    String password;

    @Test
    void patientRow_needsAnAccount_andStaffRowMustNotCarryOne() {
        assertThatThrownBy(() -> jdbc.update(LOG, "PATIENT", null)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_access_log_patient_account");
        assertThatThrownBy(() -> jdbc.update(LOG, "STAFF", 5L)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_access_log_patient_account");
        assertThat(jdbc.update(LOG, "PATIENT", 5L)).isEqualTo(1);
        assertThat(jdbc.update(LOG, "STAFF", null)).isEqualTo(1);
    }

    @Test
    void accessGivenBeforeV13_isEnded_andAccountsStay() {
        String name = "before_v13_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + name);
        try {
            var old = new DriverManagerDataSource(url.replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1"), username, password);
            Flyway.configure().dataSource(old).target("12").load().migrate();
            Before before = new Before(new JdbcTemplate(old));

            long linked = before.patient();
            long account = before.account(linked);
            long active = before.link(account, linked, null);
            long used = before.token(account, linked, true);
            long unused = before.token(account, linked, false);
            long movedAway = before.link(account, linked, "moved");
            long session = before.session(account, false, null);
            long rotated = before.session(account, true, null);
            long signedOut = before.session(account, true, "logout");

            Flyway.configure().dataSource(old).load().migrate();

            Map<String, Object> ended = before.row("patient_account_link", active);
            assertThat(ended.get("unlinked_at")).isNotNull();
            assertThat(ended.get("unlinked_by_staff_role_id")).isNull();
            assertThat(ended.get("unlink_reason")).isEqualTo("Links are now given by a doctor");
            assertThat(before.row("patient_account_link", movedAway).get("unlink_reason")).isEqualTo("moved");
            assertThat(before.row("patient_setup_token", unused).get("superseded_at")).isNotNull();
            assertThat(before.row("patient_setup_token", used).get("superseded_at")).isNull();
            // A browser signed in from the desk's link must not see what a doctor's link opens later.
            for (long open : new long[] {session, rotated}) {
                assertThat(before.row("patient_refresh_token", open).get("revoked_at")).isNotNull();
                assertThat(before.row("patient_refresh_token", open).get("revoked_reason"))
                        .isEqualTo("Links are now given by a doctor");
            }
            assertThat(before.row("patient_refresh_token", signedOut).get("revoked_reason")).isEqualTo("logout");
            assertThat(before.row("patient_account", account)).containsEntry("credential_version", 1);
            assertThat(before.row("patient_account", account)).containsEntry("status", "ACTIVE")
                    .containsEntry("email", "mona@example.test").containsEntry("password_hash", "hash");
        } finally {
            jdbc.execute("DROP DATABASE " + name + " WITH (FORCE)");
        }
    }

    /** Rows as PR 1 wrote them. */
    private static final class Before {

        private final JdbcTemplate db;
        private final StaffFixtures.Member desk;

        Before(JdbcTemplate db) {
            this.db = db;
            StaffFixtures staff = new StaffFixtures(db);
            this.desk = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        }

        long patient() {
            long person = id("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id");
            return id("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                    + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', "
                    + "'01001234567') RETURNING id", desk.facilityId(), person);
        }

        long account(long patient) {
            return id("INSERT INTO patient_account (person_id, status, email, password_hash, activated_at) SELECT "
                    + "person_id, 'ACTIVE', 'mona@example.test', 'hash', now() FROM patient WHERE id = ? RETURNING id",
                    patient);
        }

        long link(long account, long patient, String endedBecause) {
            return id("INSERT INTO patient_account_link (patient_account_id, patient_id, facility_id, "
                    + "linked_by_staff_role_id, unlinked_at, unlink_reason) VALUES (?, ?, ?, ?, "
                    + "CASE WHEN ?::text IS NULL THEN NULL ELSE now() END, ?) RETURNING id",
                    account, patient, desk.facilityId(), desk.grantId(), endedBecause, endedBecause);
        }

        long token(long account, long patient, boolean used) {
            return id("INSERT INTO patient_setup_token (patient_account_id, patient_id, facility_id, "
                    + "created_by_staff_role_id, token_hash, expires_at, used_at) VALUES (?, ?, ?, ?, ?, "
                    + "now() + interval '72 hours', CASE WHEN ? THEN now() END) RETURNING id",
                    account, patient, desk.facilityId(), desk.grantId(),
                    (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""), used);
        }

        long session(long account, boolean used, String endedBecause) {
            return id("INSERT INTO patient_refresh_token (patient_account_id, token_hash, session_started_at, "
                    + "expires_at, used_at, revoked_at, revoked_reason) VALUES (?, ?, now(), now() + interval '14 days', "
                    + "CASE WHEN ? THEN now() END, CASE WHEN ?::text IS NULL THEN NULL ELSE now() END, ?) RETURNING id",
                    account, (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""), used,
                    endedBecause, endedBecause);
        }

        Map<String, Object> row(String table, long id) {
            return db.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
        }

        private long id(String sql, Object... args) {
            return db.queryForObject(sql, Long.class, args);
        }
    }
}
