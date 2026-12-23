package com.carepath.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.carepath.security.CarePathSecurityProperties;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-identity sign-in lockout (AUTH-R6…R8), ported from legacy.
 *
 * <p>Schedule (legacy): the 5th consecutive failure locks for 1 minute, each
 * further failure doubles it, capped at 30 minutes; a success clears the count.
 * The lock is checked <em>before</em> the password, and failures count for
 * addresses that do not exist, so a lock reveals nothing about which accounts do.
 *
 * <h2>Changes from legacy</h2>
 * <ul>
 *   <li><strong>No lost updates (ADR-002).</strong> Legacy read the row, added one
 *       and saved, and dropped the second of two concurrent first failures. Here a
 *       failure is one {@code INSERT … ON CONFLICT DO UPDATE} that increments in
 *       the database and computes {@code locked_until} from the new count.</li>
 *   <li><strong>Keys are HMACs (AUTH-R1/R4).</strong> {@code HMAC-SHA256(
 *       RATE_LIMIT_KEY_SECRET, "lockout:" + realm + …)}: the table holds no email,
 *       and the {@code lockout:} label keeps these distinct from rate-limit keys.</li>
 *   <li>A success resets the counters with an UPDATE (no DELETE grant, A1).</li>
 * </ul>
 *
 * <p>Every method runs in its own transaction, so a refused login's rollback can
 * never undo the failure it recorded (AUTH-R8).
 */
@Service
public class LoginAttemptService {

    private static final String HMAC = "HmacSHA256";

    private static final String RECORD_FAILURE = """
            INSERT INTO login_attempt (identity_key, consecutive_failures, first_failure_at, last_failure_at, locked_until)
            VALUES (:key, 1, now(), now(),
                    CASE WHEN 1 >= :max THEN now() + make_interval(secs => :baseSecs) END)
            ON CONFLICT (identity_key) DO UPDATE SET
                consecutive_failures = login_attempt.consecutive_failures + 1,
                first_failure_at = COALESCE(login_attempt.first_failure_at, now()),
                last_failure_at = now(),
                locked_until = CASE WHEN login_attempt.consecutive_failures + 1 >= :max
                    THEN now() + make_interval(secs => LEAST(:baseSecs
                            * power(2, LEAST(login_attempt.consecutive_failures + 1 - :max, 31)), :maxSecs))
                    END
            """;

    private static final String RESET = """
            UPDATE login_attempt
               SET consecutive_failures = 0, first_failure_at = NULL, last_failure_at = NULL, locked_until = NULL
             WHERE identity_key = :key
            """;

    private static final String LOCKED_UNTIL =
            "SELECT locked_until FROM login_attempt WHERE identity_key = :key AND locked_until > now()";

    private final NamedParameterJdbcTemplate jdbc;
    private final CarePathSecurityProperties.Lockout config;
    private final SecretKeySpec keySecret;

    public LoginAttemptService(NamedParameterJdbcTemplate jdbc, CarePathSecurityProperties properties) {
        this.jdbc = jdbc;
        this.config = properties.getLockout();
        String secret = properties.getRateLimit().getKeySecret();
        if (secret == null || secret.isBlank()) {
            // ${RATE_LIMIT_KEY_SECRET:} resolves to "", not null (A0 carry).
            throw new IllegalStateException("carepath.security.rate-limit.key-secret must be set");
        }
        this.keySecret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC);
    }

    /** Staff emails are unique per facility, so the facility is part of the key. */
    public String staffKey(long facilityId, String email) {
        return hmac("lockout:STAFF:" + facilityId + ":" + normalise(email));
    }

    public String platformKey(String email) {
        return hmac("lockout:PLATFORM:" + normalise(email));
    }

    /** Patient emails are unique across the portal. */
    public String patientKey(String email) {
        return hmac("lockout:PATIENT:" + normalise(email));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void assertNotLocked(String identityKey) {
        List<OffsetDateTime> until = jdbc.queryForList(LOCKED_UNTIL, Map.of("key", identityKey), OffsetDateTime.class);
        if (!until.isEmpty()) {
            Duration remaining = Duration.between(OffsetDateTime.now(), until.get(0));
            throw new AccountLockedException(remaining.isNegative() ? Duration.ofSeconds(1) : remaining);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String identityKey) {
        jdbc.update(RECORD_FAILURE, Map.of(
                "key", identityKey,
                "max", config.getMaxFailures(),
                "baseSecs", (double) config.getBaseLockout().toSeconds(),
                "maxSecs", (double) config.getMaxLockout().toSeconds()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(String identityKey) {
        jdbc.update(RESET, Map.of("key", identityKey));
    }

    /** The lock window after {@code failures} consecutive failures; the SQL above computes the same curve. */
    Duration lockoutFor(int failures) {
        int excess = Math.max(0, failures - config.getMaxFailures());
        if (excess >= 32) {
            return config.getMaxLockout();
        }
        Duration backoff = config.getBaseLockout().multipliedBy(1L << excess);
        return backoff.compareTo(config.getMaxLockout()) > 0 ? config.getMaxLockout() : backoff;
    }

    private String hmac(String value) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(keySecret);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC-SHA256 unavailable");
        }
    }

    private static String normalise(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
