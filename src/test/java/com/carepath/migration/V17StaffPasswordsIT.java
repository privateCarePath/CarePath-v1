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

/** V17: a staff login counts its passwords, and a link says what it is for and who made it (STP-5 to 8). */
class V17StaffPasswordsIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.datasource.username}")
    String username;
    @Value("${spring.datasource.password}")
    String password;

    @Test
    void rowsFromBeforeV17_keepWorking() {
        String name = "before_v17_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + name);
        try {
            var old = new DriverManagerDataSource(url.replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1"), username, password);
            Flyway.configure().dataSource(old).target("16").load().migrate();
            JdbcTemplate db = new JdbcTemplate(old);
            StaffFixtures staff = new StaffFixtures(db);
            StaffFixtures.Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
            long invite = staff.openInvite(nurse);
            long session = db.queryForObject("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, "
                    + "expires_at) VALUES ('STAFF', ?, ?, 'old', now() + interval '1 day') RETURNING id", Long.class,
                    nurse.userId(), nurse.facilityId());

            Flyway.configure().dataSource(old).load().migrate();

            Map<String, Object> login = db.queryForMap("SELECT * FROM app_user WHERE id = ?", nurse.userId());
            assertThat(login).containsEntry("credential_version", 0).containsEntry("password_changed_at", null)
                    .containsEntry("password_link_by", null);
            assertThat(db.queryForMap("SELECT * FROM refresh_token WHERE id = ?", session))
                    .containsEntry("credential_version", 0).containsEntry("revoked_at", null);
            assertThat(db.queryForMap("SELECT * FROM invite_token WHERE id = ?", invite))
                    .containsEntry("purpose", "INVITE").containsEntry("issued_by", null);
        } finally {
            jdbc.execute("DROP DATABASE " + name + " WITH (FORCE)");
        }
    }

    @Test
    void aLink_isAnInviteOrAPasswordLink() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        StaffFixtures.Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at, purpose) "
                + "VALUES (?, ?, ?, now(), 'OTHER')", nurse.facilityId(), nurse.userId(), "v17-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_invite_token_purpose");
    }
}
