package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Lockout lifecycle against the real table, and the ADR-002 lost update (review focus 3). */
class LoginAttemptServiceIT extends IntegrationTest {

    @Autowired
    private LoginAttemptService attempts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactions;

    @Test
    void doesNotLockBeforeTheThreshold_andLocksAtIt() {
        String key = freshKey();
        for (int i = 0; i < 4; i++) {
            attempts.recordFailure(key);
        }
        assertThat(failures(key)).isEqualTo(4);
        assertThatCode(() -> attempts.assertNotLocked(key)).doesNotThrowAnyException();

        attempts.recordFailure(key);

        assertThatThrownBy(() -> attempts.assertNotLocked(key))
                .isInstanceOf(AccountLockedException.class)
                .satisfies(e -> assertThat(((AccountLockedException) e).retryAfter()).isPositive());
    }

    @Test
    void anExpiredLock_nolongerBlocks() {
        String key = freshKey();
        for (int i = 0; i < 5; i++) {
            attempts.recordFailure(key);
        }
        jdbc.update("UPDATE login_attempt SET locked_until = now() - interval '1 second' WHERE identity_key = ?", key);

        assertThatCode(() -> attempts.assertNotLocked(key)).doesNotThrowAnyException();
    }

    @Test
    void aSuccessfulLoginClearsTheCounter() {
        String key = freshKey();
        for (int i = 0; i < 5; i++) {
            attempts.recordFailure(key);
        }
        attempts.recordSuccess(key);

        assertThat(failures(key)).isZero();
        assertThatCode(() -> attempts.assertNotLocked(key)).doesNotThrowAnyException();
    }

    /** The SQL upsert and LoginAttemptService.lockoutFor compute the same window. */
    @Test
    void theSqlBackoffMatchesTheJavaCurve() {
        String key = freshKey();
        for (int failures = 1; failures <= 7; failures++) {
            attempts.recordFailure(key);
            Double seconds = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM locked_until - last_failure_at) "
                    + "FROM login_attempt WHERE identity_key = ?", Double.class, key);
            if (failures < 5) {
                assertThat(seconds).as("failure " + failures).isNull();
            } else {
                assertThat(seconds).as("failure " + failures)
                        .isEqualTo((double) attempts.lockoutFor(failures).toSeconds());
            }
        }
    }

    /** Not an enumeration oracle: the service sees a key, never an account. */
    @Test
    void countsFailuresForAddressesThatDoNotExist() {
        String key = attempts.platformKey("nobody-" + UUID.randomUUID() + "@nowhere.example");
        attempts.recordFailure(key);

        assertThat(failures(key)).isEqualTo(1);
    }

    @Test
    void concurrentFailures_areAllCounted() throws Exception {
        String key = freshKey();
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                runs.add(pool.submit(() -> {
                    start.await();
                    attempts.recordFailure(key);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> run : runs) {
                run.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(failures(key)).isEqualTo(threads);
    }

    /** AUTH-R8: a failure is recorded in its own transaction and survives the login's rollback. */
    @Test
    void failureSurvivesOuterRollback() {
        String key = freshKey();
        transactions.executeWithoutResult(status -> {
            attempts.recordFailure(key);
            status.setRollbackOnly();
        });

        assertThat(failures(key)).isEqualTo(1);
    }

    @Test
    void keysAreHmacs_noEmailInTheTable() {
        String email = "secret-" + UUID.randomUUID() + "@example.test";
        attempts.recordFailure(attempts.staffKey(1L, email));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_attempt WHERE identity_key LIKE ?",
                Integer.class, "%" + email.substring(0, 10) + "%")).isZero();
        assertThat(failures(attempts.staffKey(1L, email))).isEqualTo(1);
    }

    private String freshKey() {
        return attempts.staffKey(1L, "user-" + UUID.randomUUID() + "@example.test");
    }

    private int failures(String key) {
        List<Integer> rows = jdbc.queryForList(
                "SELECT consecutive_failures FROM login_attempt WHERE identity_key = ?", Integer.class, key);
        return rows.isEmpty() ? 0 : rows.get(0);
    }
}
