package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

class V1FoundationIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void facilityTypeRejectsLab() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO facility (type, name) VALUES ('LAB', 'Out of scope lab')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("INSERT INTO facility (type, name) VALUES ('CLINIC', 'In scope')")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT verification_status FROM facility WHERE name = 'In scope'", String.class))
                .isEqualTo("PENDING");
    }

    @Test
    void rejectedRequiresReason() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO facility (type, name, verification_status) VALUES ('CLINIC', 'No reason', 'REJECTED')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update(
                "INSERT INTO facility (type, name, verification_status, rejection_reason) "
                        + "VALUES ('CLINIC', 'With reason', 'REJECTED', 'incomplete licence')")).isEqualTo(1);
    }

    // Privileges (no DELETE on any table, platform_admin without UPDATE) are
    // asserted across every table in V2FacilityStaffIT.
}
