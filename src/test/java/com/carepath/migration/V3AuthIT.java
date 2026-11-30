package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V3: refresh tokens (STAFF only, D16), invite tokens, and HMAC-keyed login attempts. */
class V3AuthIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void refreshTokenIsStaffOnly() {
        long[] user = user();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, "
                + "expires_at) VALUES ('PATIENT', ?, ?, ?, now() + interval '1 day')", user[1], user[0], hex()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO refresh_token (subject_type, token_hash, expires_at) "
                + "VALUES ('STAFF', ?, now() + interval '1 day')", hex()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, expires_at) "
                + "VALUES ('STAFF', ?, ?, ?, now() + interval '1 day')", user[1], user[0], hex())).isEqualTo(1);
    }

    @Test
    void refreshTokenHashIsUnique() {
        long[] user = user();
        String hash = hex();
        jdbc.update("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, expires_at) "
                + "VALUES ('STAFF', ?, ?, ?, now() + interval '1 day')", user[1], user[0], hash);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, "
                + "expires_at) VALUES ('STAFF', ?, ?, ?, now() + interval '1 day')", user[1], user[0], hash))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_refresh_token_hash");
    }

    @Test
    void oneOpenInvitePerUser() {
        long[] user = user();
        long first = jdbc.queryForObject("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at) "
                + "VALUES (?, ?, ?, now() + interval '72 hours') RETURNING id", Long.class, user[0], user[1], hex());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at) "
                + "VALUES (?, ?, ?, now() + interval '72 hours')", user[0], user[1], hex()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_invite_token_open");
        jdbc.update("UPDATE invite_token SET superseded_at = now() WHERE id = ?", first);
        assertThat(jdbc.update("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at) "
                + "VALUES (?, ?, ?, now() + interval '72 hours')", user[0], user[1], hex())).isEqualTo(1);
    }

    @Test
    void loginAttemptKeyMustBeHex64() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO login_attempt (identity_key) VALUES ('STAFF:1:a@b.test')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_login_attempt_identity_key_hex");
        assertThat(jdbc.update("INSERT INTO login_attempt (identity_key) VALUES (?)", hex())).isEqualTo(1);
    }

    @Test
    void authTablesAreSelectInsertUpdate() {
        for (String table : new String[] {"refresh_token", "invite_token", "login_attempt"}) {
            for (String privilege : new String[] {"SELECT", "INSERT", "UPDATE"}) {
                assertThat(jdbc.queryForObject("SELECT has_table_privilege('carepath_app', ?, ?)", Boolean.class,
                        table, privilege)).as(table + " " + privilege).isTrue();
            }
        }
    }

    /** {facilityId, userId} of a fresh inactive user. */
    private long[] user() {
        long facility = jdbc.queryForObject("INSERT INTO facility (type, name) VALUES ('CLINIC', 'V3') RETURNING id",
                Long.class);
        long user = jdbc.queryForObject("INSERT INTO app_user (facility_id, full_name, email, active) "
                + "VALUES (?, 'U', ?, FALSE) RETURNING id", Long.class, facility, "u-" + UUID.randomUUID() + "@x.test");
        return new long[] {facility, user};
    }

    private static String hex() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }
}
