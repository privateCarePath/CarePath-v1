package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.repository.RefreshTokenRepository;
import com.carepath.security.Tokens;
import com.carepath.service.CredentialCleanupJob;
import com.carepath.support.AppRoleIntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** REL-9, as the deployed application's database user: exactly the spent sign-in rows go. */
@AutoConfigureMockMvc
class V20PurgeSpentCredentialsIT extends AppRoleIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    RefreshTokenRepository repository;
    @Autowired
    CredentialCleanupJob job;
    @Autowired
    MockMvc mockMvc;
    @Autowired
    PlatformTransactionManager transactions;

    private StaffFixtures staff;
    private long clinic;
    private Member nurse;
    private long account;
    private long patient;

    @BeforeEach
    void someone() {
        repository.purgeSpent();
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        nurse = staff.active(clinic, StaffType.NURSE);
        long person = id("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id");
        patient = id("INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name, "
                + "normalized_full_name, phone) VALUES (?, ?, 1, 'PASSPORT', 'A1234567', 'Mona Ali', 'mona ali', "
                + "'01001234567') RETURNING id", clinic, person);
        account = id("INSERT INTO patient_account (person_id) VALUES (?) RETURNING id", person);
    }

    @Test
    void sessions() {
        long operator = PlatformFixtures.seededAdminId(jdbc);
        List<Long> gone = List.of(
                session("refresh_token", "31 days", "NULL"), session("platform_refresh_token", "31 days", "NULL"),
                session("patient_refresh_token", "31 days", "NULL"), session("refresh_token", "31 days", "now()"));
        long staffKept = session("refresh_token", "29 days", "NULL");
        long operatorKept = session("platform_refresh_token", "29 days", "NULL");
        long patientKept = session("patient_refresh_token", "29 days", "NULL");
        // Signed out, but its end is still ahead: a replay of it must still be recognised.
        long revoked = session("refresh_token", "-1 hour", "now()");

        RefreshTokenRepository.Purged purged = repository.purgeSpent();

        assertThat(purged.getSessions()).isEqualTo(gone.size());
        assertThat(ids("refresh_token WHERE user_id = " + nurse.userId())).containsExactly(staffKept, revoked);
        assertThat(ids("platform_refresh_token WHERE platform_admin_id = " + operator)).contains(operatorKept)
                .doesNotContain(gone.get(1));
        assertThat(ids("patient_refresh_token WHERE patient_account_id = " + account)).containsExactly(patientKept);
    }

    @Test
    void links() {
        invite("31 days", "now()", "NULL");
        invite("31 days", "NULL", "now()");
        long usedLately = invite("29 days", "now()", "NULL");
        long open = invite("400 days", "NULL", "NULL");
        setup("31 days", "now()", "NULL");
        setup("31 days", "NULL", "now()");
        long replacedLately = setup("29 days", "NULL", "now()");
        long openSetup = setup("400 days", "NULL", "NULL");
        reset("31 days", "NULL");
        reset("31 days", "now()");
        long resetLately = reset("29 days", "NULL");

        assertThat(repository.purgeSpent().getLinks()).isEqualTo(6);

        assertThat(ids("invite_token WHERE user_id = " + nurse.userId())).containsExactly(usedLately, open);
        assertThat(ids("patient_setup_token WHERE patient_id = " + patient)).containsExactly(replacedLately, openSetup);
        assertThat(ids("password_reset_link WHERE user_id = " + nurse.userId())).containsExactly(resetLately);
    }

    @Test
    void lockouts() {
        long old = attempt("now() - interval '8 days'", "NULL");
        long forgiven = attempt("NULL", "NULL");
        long recent = attempt("now() - interval '6 days'", "NULL");
        long locked = attempt("now() - interval '8 days'", "now() + interval '1 hour'");
        long lockOver = attempt("now() - interval '8 days'", "now() - interval '7 days'");

        assertThat(repository.purgeSpent().getLockouts()).isGreaterThanOrEqualTo(3);

        assertThat(ids("login_attempt")).contains(recent, locked).doesNotContain(old, forgiven, lockOver);
    }

    /** Review Focus 4: the wrong password that comes while the old count is being deleted still counts. */
    @Test
    void aFailedSignInDuringTheCleanUp_isKept() throws Exception {
        long old = attempt("now() - interval '8 days'", "NULL");
        var other = Executors.newSingleThreadExecutor();
        try {
            Future<Long> cleanUp = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.update("UPDATE login_attempt SET consecutive_failures = consecutive_failures + 1, "
                        + "last_failure_at = now() WHERE id = ?", old);
                Future<Long> waiting = other.submit(() -> repository.purgeSpent().getLockouts());
                try {
                    for (int tries = 0; tries < 200 && jdbc.queryForObject(
                            "SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0; tries++) {
                        Thread.sleep(50);
                    }
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return waiting;
            });
            cleanUp.get(20, TimeUnit.SECONDS);
        } finally {
            other.shutdownNow();
        }
        assertThat(ids("login_attempt")).contains(old);
    }

    @ParameterizedTest
    @ValueSource(strings = {"refresh_token", "platform_refresh_token", "patient_refresh_token", "invite_token",
            "patient_setup_token", "password_reset_link", "login_attempt"})
    void theAppStillCannotDelete(String table) {
        assertThatThrownBy(() -> jdbc.update("DELETE FROM " + table)).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageContaining("permission denied for table " + table);
    }

    @Test
    void theStaffPageStillShowsAnExpiredInvite() throws Exception {
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member invited = staff.pending(clinic, StaffType.RECEPTIONIST);
        jdbc.update("UPDATE invite_token SET expires_at = now() - interval '400 days' WHERE id = ?",
                staff.openInvite(invited));

        job.run();

        mockMvc.perform(get("/api/v1/clinic/staff/pending").with(admin.auth())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].staff_role_id").value(invited.grantId()))
                .andExpect(jsonPath("$[0].invite_expires_at").exists());
    }

    // ------------------------------------------------------------------------------------------

    /** A session that ended this long ago. */
    private long session(String table, String ago, String revokedAt) {
        return switch (table) {
            case "refresh_token" -> id("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, "
                    + "expires_at, revoked_at) VALUES ('STAFF', ?, ?, ?, now() - ?::interval, " + revokedAt + ") RETURNING id",
                    nurse.userId(), clinic, hash(), ago);
            case "platform_refresh_token" -> id("INSERT INTO platform_refresh_token (platform_admin_id, token_hash, "
                    + "session_started_at, expires_at) VALUES (?, ?, now(), now() - ?::interval) RETURNING id",
                    PlatformFixtures.seededAdminId(jdbc), hash(), ago);
            default -> id("INSERT INTO patient_refresh_token (patient_account_id, token_hash, session_started_at, "
                    + "expires_at) VALUES (?, ?, now(), now() - ?::interval) RETURNING id", account, hash(), ago);
        };
    }

    private long invite(String ago, String used, String replaced) {
        return id("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at, used_at, superseded_at) "
                + "VALUES (?, ?, ?, now() - ?::interval, " + used + ", " + replaced + ") RETURNING id",
                clinic, nurse.userId(), hash(), ago);
    }

    private long setup(String ago, String used, String replaced) {
        return id("INSERT INTO patient_setup_token (patient_account_id, patient_id, facility_id, "
                + "created_by_staff_role_id, token_hash, expires_at, used_at, superseded_at) "
                + "VALUES (?, ?, ?, ?, ?, now() - ?::interval, " + used + ", " + replaced + ") RETURNING id",
                account, patient, clinic, nurse.grantId(), hash(), ago);
    }

    private long reset(String ago, String used) {
        return id("INSERT INTO password_reset_link (facility_id, user_id, token_hash, credential_version, expires_at, "
                + "used_at) VALUES (?, ?, ?, 0, now() - ?::interval, " + used + ") RETURNING id",
                clinic, nurse.userId(), hash(), ago);
    }

    private long attempt(String lastFailure, String lockedUntil) {
        return id("INSERT INTO login_attempt (identity_key, consecutive_failures, last_failure_at, locked_until) "
                + "VALUES (?, 5, " + lastFailure + ", " + lockedUntil + ") RETURNING id", hash());
    }

    private long id(String insert, Object... values) {
        return jdbc.queryForObject(insert, Long.class, values);
    }

    private List<Long> ids(String from) {
        return jdbc.queryForList("SELECT id FROM " + from + " ORDER BY id", Long.class);
    }

    private static String hash() {
        return Tokens.sha256Hex(UUID.randomUUID().toString());
    }
}
