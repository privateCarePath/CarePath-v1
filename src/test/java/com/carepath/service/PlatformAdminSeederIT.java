package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.config.PlatformAdminProperties;
import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * ADR-002 seeder race: legacy checked {@code count() > 0} and then saved, so two
 * instances starting together could both insert, and it logged the email. The
 * seeder now inserts with {@code ON CONFLICT (email) DO NOTHING} and logs no email.
 */
@ExtendWith(OutputCaptureExtension.class)
class PlatformAdminSeederIT extends IntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void twoConcurrentSeeds_oneRow_noEmailInLogs(CapturedOutput output) throws Exception {
        String email = "ops-" + UUID.randomUUID() + "@example.test";
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                PlatformAdminSeeder seeder = seeder(email, "a-strong-platform-password");
                runs.add(pool.submit(() -> {
                    start.await();
                    seeder.seed();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> run : runs) {
                run.get(30, TimeUnit.SECONDS); // neither instance fails to boot
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(rows(email)).isEqualTo(1);
        assertThat(output.getAll())
                .contains("platform admin seeded")
                .contains("platform admin present")
                .doesNotContain(email);
    }

    @Test
    void restartIsANoOp() {
        String email = "ops-" + UUID.randomUUID() + "@example.test";
        seeder(email, "first-platform-password").seed();
        String hash = jdbc.queryForObject("SELECT password_hash FROM platform_admin WHERE email = ?", String.class, email);

        // R12: a changed password after the row exists does nothing.
        seeder(email, "second-platform-password").seed();

        assertThat(rows(email)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM platform_admin WHERE email = ?", String.class, email))
                .isEqualTo(hash);
        assertThat(passwordEncoder.matches("first-platform-password", hash)).isTrue();
    }

    @Test
    void theEmailIsStoredLowerCase_soCaseCannotDuplicateTheAdmin() {
        String local = "ops-" + UUID.randomUUID();
        seeder(" " + local.toUpperCase() + "@Example.TEST ", "a-strong-platform-password").seed();
        seeder(local + "@example.test", "a-strong-platform-password").seed();

        assertThat(rows(local + "@example.test")).isEqualTo(1);
    }

    @Test
    void theConfiguredAdminWasSeededAtStartup() {
        assertThat(rows("platform-admin@carepath.test")).isEqualTo(1);
    }

    private PlatformAdminSeeder seeder(String email, String password) {
        PlatformAdminProperties properties = new PlatformAdminProperties();
        properties.setEmail(email);
        properties.setPassword(password);
        return new PlatformAdminSeeder(jdbc, properties, passwordEncoder);
    }

    private int rows(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM platform_admin WHERE email = ?", Integer.class, email);
    }
}
