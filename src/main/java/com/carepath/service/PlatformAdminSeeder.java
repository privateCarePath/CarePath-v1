package com.carepath.service;

import com.carepath.config.PlatformAdminProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Creates the configured platform admin on startup, once.
 *
 * <h2>Race-free (ADR-002)</h2>
 * Legacy checked {@code count() > 0} and then saved, so two instances starting
 * together could both insert. This is a single
 * {@code INSERT … ON CONFLICT (email) DO NOTHING}: the unique constraint decides,
 * every instance boots, and exactly one row exists. The email is lower-cased
 * first (R6), so letter case cannot make a second row.
 *
 * <h2>Never updates (R12)</h2>
 * Once the row exists, a changed {@code PLATFORM_ADMIN_PASSWORD} does nothing,
 * and the application role has no UPDATE on {@code platform_admin} (R13). A
 * changed {@code PLATFORM_ADMIN_EMAIL} seeds an additional admin.
 *
 * <h2>Logs</h2>
 * "platform admin seeded" or "platform admin present" at INFO, never the email.
 */
@Component
@EnableConfigurationProperties(PlatformAdminProperties.class)
public class PlatformAdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlatformAdminSeeder.class);

    private static final String INSERT = "INSERT INTO platform_admin (email, password_hash, active) "
            + "VALUES (?, ?, TRUE) ON CONFLICT (email) DO NOTHING";

    private final JdbcTemplate jdbc;
    private final PlatformAdminProperties properties;
    private final PasswordEncoder passwordEncoder;

    public PlatformAdminSeeder(JdbcTemplate jdbc, PlatformAdminProperties properties, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    /** Inserts the configured admin unless one with that email exists. Safe to run concurrently. */
    public void seed() {
        String email = PersonIdentityService.normalizeEmail(properties.getEmail());
        if (email == null || !StringUtils.hasText(properties.getPassword())) {
            log.warn("platform admin not configured (PLATFORM_ADMIN_EMAIL/PLATFORM_ADMIN_PASSWORD); "
                    + "nothing seeded");
            return;
        }
        int inserted = jdbc.update(INSERT, email, passwordEncoder.encode(properties.getPassword()));
        log.info(inserted == 1 ? "platform admin seeded" : "platform admin present");
    }
}
