package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.carepath.support.AppRoleIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Hibernate logs the database's error message, and so does a migration that fails at startup, so a row's
 * values must not be in it. As deployed, migrations have a connection of their own.
 */
class DatabaseErrorDetailIT extends AppRoleIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;

    @Test
    void aDatabaseError_namesTheColumn_withoutTheRowsValues() {
        assertNoValuesIn(jdbc);
    }

    @Test
    void neitherDoesAMigrationsError() {
        assertNoValuesIn(new JdbcTemplate(flyway.getConfiguration().getDataSource()));
    }

    private static void assertNoValuesIn(JdbcTemplate jdbc) {
        Throwable refused = catchThrowable(() -> jdbc.update(
                "INSERT INTO patient_account (email) VALUES (?)", "mona@patient.test"));

        assertThat(refused).rootCause().message()
                .contains("person_id").doesNotContain("mona@patient.test");
    }
}
