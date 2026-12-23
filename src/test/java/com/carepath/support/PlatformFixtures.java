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

    /**
     * Removes every clinic and what belongs to it. The platform list refuses more than 500 clinics, and
     * all test classes share one database, so a test that reads the whole list first makes room for its own.
     */
    public static void clearFacilities(JdbcTemplate jdbc) {
        jdbc.execute("TRUNCATE facility CASCADE");
    }

    public static long facility(JdbcTemplate jdbc, String status) {
        if ("REJECTED".equals(status)) {
            return jdbc.queryForObject("INSERT INTO facility (type, name, verification_status, rejection_reason) "
                    + "VALUES ('CLINIC', 'Fixture clinic', 'REJECTED', 'fixture') RETURNING id", Long.class);
        }
        return jdbc.queryForObject("INSERT INTO facility (type, name, verification_status) "
                + "VALUES ('CLINIC', 'Fixture clinic', ?) RETURNING id", Long.class, status);
    }

    /** A clinic with the details verification needs: a phone and a licence of its own (V8). */
    public static long completeFacility(JdbcTemplate jdbc, String status) {
        return jdbc.queryForObject("INSERT INTO facility (type, name, phone, license_number, verification_status) "
                + "VALUES ('CLINIC', 'Fixture clinic', '0862345561', ?, ?) RETURNING id", Long.class,
                "MOH-FX-" + java.util.UUID.randomUUID(), status);
    }

    /** The body that verifies a PENDING clinic: the three checks (#3). */
    public static final String ALL_CHECKS = "{\"checks\":[\"LICENCE\",\"PHONE\",\"ADDRESS\"]}";
}
