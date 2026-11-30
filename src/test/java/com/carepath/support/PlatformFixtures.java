package com.carepath.support;

import org.springframework.jdbc.core.JdbcTemplate;

/** Shared rows for platform tests. */
public final class PlatformFixtures {

    /** The admin the test profile seeds on startup (application-test.yml). */
    public static final String SEEDED_ADMIN_EMAIL = "platform-admin@carepath.test";

    private PlatformFixtures() {
    }

    public static long seededAdminId(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT id FROM platform_admin WHERE email = ?", Long.class, SEEDED_ADMIN_EMAIL);
    }

    public static long facility(JdbcTemplate jdbc, String status) {
        if ("REJECTED".equals(status)) {
            return jdbc.queryForObject("INSERT INTO facility (type, name, verification_status, rejection_reason) "
                    + "VALUES ('CLINIC', 'Fixture clinic', 'REJECTED', 'fixture') RETURNING id", Long.class);
        }
        return jdbc.queryForObject("INSERT INTO facility (type, name, verification_status) "
                + "VALUES ('CLINIC', 'Fixture clinic', ?) RETURNING id", Long.class, status);
    }
}
