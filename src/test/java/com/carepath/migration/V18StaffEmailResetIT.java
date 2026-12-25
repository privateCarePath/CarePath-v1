package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V18: no email typed before it counts as confirmed (SER-1). */
class V18StaffEmailResetIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Value("${spring.datasource.url}")
    String url;
    @Value("${spring.datasource.username}")
    String username;
    @Value("${spring.datasource.password}")
    String password;

    @Test
    void aLoginFromBeforeV18_isNotConfirmed() {
        String name = "before_v18_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + name);
        try {
            var old = new DriverManagerDataSource(url.replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1"), username, password);
            Flyway.configure().dataSource(old).target("17").load().migrate();
            JdbcTemplate db = new JdbcTemplate(old);
            StaffFixtures staff = new StaffFixtures(db);
            long nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE).userId();

            Flyway.configure().dataSource(old).load().migrate();

            assertThat(db.queryForMap("SELECT * FROM app_user WHERE id = ?", nurse))
                    .containsEntry("email_confirmed_at", null);
        } finally {
            jdbc.execute("DROP DATABASE " + name + " WITH (FORCE)");
        }
    }
}
