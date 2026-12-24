package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Hibernate logs the database's error message, so a row's values must not be in it. */
class DatabaseErrorDetailIT extends IntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aDatabaseError_namesTheColumn_withoutTheRowsValues() {
        Throwable refused = catchThrowable(() -> jdbc.update(
                "INSERT INTO patient_account (email) VALUES (?)", "mona@patient.test"));

        assertThat(refused).rootCause().message()
                .contains("person_id").doesNotContain("mona@patient.test");
    }
}
