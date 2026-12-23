package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.domain.StaffType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V12: portal accounts, their per-clinic links and their setup links (POR-1, 3, 4, 5).
 * The database itself keeps one account per person, one active link per patient file
 * and one open setup link per account.
 */
class V12PatientPortalIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    private StaffFixtures.Member admin;
    private long person;
    private long patient;

    @BeforeEach
    void setUp() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        admin = staff.active(staff.verifiedClinic(), StaffType.ADMIN);
        person = person();
        patient = jdbc.queryForObject(
                "INSERT INTO patient (facility_id, person_id, file_no, identifier_type, full_name, "
                        + "normalized_full_name, phone) VALUES (?, ?, 1, 'NATIONAL_ID', 'Mona Ali', 'mona ali', "
                        + "'01001234567') RETURNING id", Long.class, admin.facilityId(), person);
    }

    @Test
    void onePersonHasAtMostOneAccount() {
        pendingAccount(person);
        assertThatThrownBy(() -> pendingAccount(person)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void anActiveAccountNeedsEmailPasswordAndDate() {
        String active = "INSERT INTO patient_account (person_id, status, email, password_hash, activated_at) "
                + "VALUES (?, 'ACTIVE', ?, ?, CASE WHEN ? THEN now() END)";
        String email = email();
        assertThatThrownBy(() -> jdbc.update(active, person, null, "hash", true))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_patient_account_active");
        assertThatThrownBy(() -> jdbc.update(active, person, email, null, true))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_patient_account_active");
        assertThatThrownBy(() -> jdbc.update(active, person, email, "hash", false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_patient_account_active");
        assertThat(jdbc.update(active, person, email, "hash", true)).isEqualTo(1);
    }

    @Test
    void emailIsUniqueAcrossAccounts_andLowerCase() {
        String email = email();
        String insert = "INSERT INTO patient_account (person_id, status, email) VALUES (?, 'PENDING_SETUP', ?)";
        assertThatThrownBy(() -> jdbc.update(insert, person, email.toUpperCase()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_patient_account_email_lower");
        jdbc.update(insert, person, email);
        long other = person();
        assertThatThrownBy(() -> jdbc.update(insert, other, email)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aPatientHasOneActiveLink_butMayBeLinkedAgainAfterUnlinking() {
        long account = pendingAccount(person);
        long link = link(account);
        assertThatThrownBy(() -> link(account)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE patient_account_link SET unlinked_at = now() WHERE id = ?", link))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_patient_account_link_unlinked");
        jdbc.update("UPDATE patient_account_link SET unlinked_at = now(), unlink_reason = 'mistake' WHERE id = ?", link);
        assertThat(link(account)).isNotEqualTo(link);
    }

    @Test
    void anAccountHasOneOpenSetupToken() {
        long account = pendingAccount(person);
        long first = setupToken(account);
        assertThatThrownBy(() -> setupToken(account)).isInstanceOf(DuplicateKeyException.class);
        jdbc.update("UPDATE patient_setup_token SET superseded_at = now() WHERE id = ?", first);
        assertThat(setupToken(account)).isNotEqualTo(first);
    }

    private long person() {
        return jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
    }

    private static String email() {
        return "mona-" + UUID.randomUUID() + "@example.test";
    }

    private long pendingAccount(long personId) {
        return jdbc.queryForObject("INSERT INTO patient_account (person_id) VALUES (?) RETURNING id", Long.class,
                personId);
    }

    private long link(long account) {
        return jdbc.queryForObject("INSERT INTO patient_account_link (patient_account_id, patient_id, facility_id, "
                + "linked_by_staff_role_id) VALUES (?, ?, ?, ?) RETURNING id", Long.class,
                account, patient, admin.facilityId(), admin.grantId());
    }

    private long setupToken(long account) {
        String hash = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        return jdbc.queryForObject("INSERT INTO patient_setup_token (patient_account_id, patient_id, facility_id, "
                + "created_by_staff_role_id, token_hash, expires_at) VALUES (?, ?, ?, ?, ?, now() + interval '72 hours') "
                + "RETURNING id", Long.class, account, patient, admin.facilityId(), admin.grantId(), hash);
    }
}
