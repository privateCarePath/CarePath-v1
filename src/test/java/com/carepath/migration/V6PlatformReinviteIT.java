package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V6: re-sending a first admin's invite is an audited platform decision. */
class V6PlatformReinviteIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void reinviteAction_isAllowed() {
        long admin = PlatformFixtures.seededAdminId(jdbc);
        long facility = PlatformFixtures.facility(jdbc, "VERIFIED");

        assertThat(insert(admin, facility, "REINVITE")).isEqualTo(1);
        assertThatThrownBy(() -> insert(admin, facility, "BOGUS"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("platform_admin_audit_log_action_check");
    }

    @Test
    void reinvite_namesTheAdminAndTheFacility() {
        long facility = PlatformFixtures.facility(jdbc, "VERIFIED");
        assertThatThrownBy(() -> insert(null, facility, "REINVITE"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("platform_admin_audit_log_decision_names_both");
    }

    private int insert(Long admin, long facility, String action) {
        return jdbc.update("INSERT INTO platform_admin_audit_log (platform_admin_id, facility_id, action) VALUES (?, ?, ?)",
                admin, facility, action);
    }
}
