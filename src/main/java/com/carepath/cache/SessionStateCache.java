package com.carepath.cache;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A short-lived Redis copy of each session's revalidation result, so the
 * per-request check in {@code SessionRevalidator} does not cost database
 * reads on every request.
 *
 * <h2>Correctness comes from eviction, not from the TTL</h2>
 * Every write through the application that removes a credential's or a staff
 * grant's authority evicts the subject's entry ({@code SessionStates}) once the
 * transaction commits. Eviction
 * also bumps a per-subject <em>generation</em>, and a fill is written only if the
 * generation is still the one read before the database was queried — so a request
 * that read the old state just before the change cannot write it back after the
 * eviction. The TTL ({@code carepath.cache.session.ttl}, default 30s) only bounds
 * changes made around the application, such as a direct database edit.
 *
 * <h2>Redis being down costs speed, never safety</h2>
 * A miss, an error and a disabled cache all mean the same thing: the filter checks
 * the database. Nothing here can make a session look valid. After a failure the
 * cache is skipped for a few seconds, so an outage does not add a connection
 * attempt to every request.
 *
 * <p>Values are tiny state strings keyed by subject id — no tokens, no PHI.
 */
@Component
@EnableConfigurationProperties(SessionStateCacheProperties.class)
public class SessionStateCache {

    private static final Logger log = LoggerFactory.getLogger(SessionStateCache.class);

    static final String KEY_PREFIX = "carepath:session:v1:";

    /** How long the cache is bypassed after Redis fails. */

    /**
     * How long a generation counter outlives its last eviction: far longer than
     * any fill (one database read) can take, which is all it has to cover.
     */
    private static final Duration GENERATION_TTL = Duration.ofHours(1);

    /** Writes the state only if the subject's generation is still the one the caller read. */
    private static final RedisScript<Long> FILL_IF_CURRENT = new DefaultRedisScript<>(
            "if (redis.call('GET', KEYS[2]) or '0') == ARGV[1] then "
                    + "redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3]) return 1 end return 0",
            Long.class);

    /** Bumps the subject's generation, then drops its cached state. */
    private static final RedisScript<Long> EVICT = new DefaultRedisScript<>(
            "redis.call('INCR', KEYS[2]) redis.call('PEXPIRE', KEYS[2], ARGV[1]) "
                    + "redis.call('DEL', KEYS[1]) return 1",
            Long.class);

    private final StringRedisTemplate redis;
    private final SessionStateCacheProperties properties;
    private final RedisAvailability availability;

    public SessionStateCache(StringRedisTemplate redis, SessionStateCacheProperties properties) {
        this.redis = redis;
        this.properties = properties;
        this.availability = new RedisAvailability(log, "Session-state cache",
                "checking sessions against the database", properties.getBackoff(), () -> { });
    }

    /** {@code staff2}: the state gained the password version, and an entry without it must not be read. */
    public static String staffKey(Long userId) {
        return KEY_PREFIX + "staff2:" + userId;
    }

    
    public static String platformAdminKey(Long platformAdminId) {
        return KEY_PREFIX + "platform:" + platformAdminId;
    }

    public static String patientAccountKey(Long patientAccountId) {
        return KEY_PREFIX + "patient:" + patientAccountId;
    }

    private static String generationKey(String key) {
        return key + ":gen";
    }

    /**
     * What a cache read found: the cached state, if any, and the subject's
     * generation at the moment of the read — to be handed back to
     * {@link #putIfCurrent}. A null generation means "do not fill": the cache is
     * disabled or Redis could not be read.
     */
    public record Lookup(Optional<String> state, String generation) {

        static final Lookup UNAVAILABLE = new Lookup(Optional.empty(), null);
    }

    /** Reads the cached state and the generation together, in one round trip. */
    public Lookup lookup(String key) {
        if (!properties.isEnabled() || !availability.shouldTry()) {
            return Lookup.UNAVAILABLE;
        }
        try {
            List<String> values = redis.opsForValue().multiGet(List.of(key, generationKey(key)));
            availability.succeeded();
            if (values == null || values.size() != 2) {
                return Lookup.UNAVAILABLE;
            }
            return new Lookup(Optional.ofNullable(values.get(0)),
                    values.get(1) == null ? "0" : values.get(1));
        } catch (RuntimeException e) {
            availability.failed(e);
            return Lookup.UNAVAILABLE;
        }
    }

    /**
     * Caches {@code state}, computed after {@code lookup} returned {@code generation},
     * unless the subject was evicted in between — then the state may predate the
     * change that evicted it, and it is dropped.
     */
    public void putIfCurrent(String key, String state, String generation) {
        if (generation == null || !properties.isEnabled() || !availability.shouldTry()) {
            return;
        }
        try {
            redis.execute(FILL_IF_CURRENT, List.of(key, generationKey(key)),
                    generation, state, Long.toString(properties.getTtl().toMillis()));
            availability.succeeded();
        } catch (RuntimeException e) {
            availability.failed(e);
        }
    }

    /**
     * Evicts the subject's entry: once the surrounding transaction commits, or at
     * once when there is none. Not before the commit — until then the database
     * still holds the old state, so an earlier eviction would only be refilled
     * with it. Each key is evicted at most once per transaction, however many
     * writes touched it (a login that updates the account twice, say), and nothing
     * is evicted on rollback. Attempted even while the cache is being bypassed: a
     * stale entry must not outlive an outage that merely made one eviction fail.
     */
    public void evict(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            pendingEvictions().keys.add(key);
        } else {
            evictNow(key);
        }
    }

    /** This transaction's eviction list, registered on first use. */
    private PendingEvictions pendingEvictions() {
        for (TransactionSynchronization registered : TransactionSynchronizationManager.getSynchronizations()) {
            if (registered instanceof PendingEvictions pending && pending.owner() == this) {
                return pending;
            }
        }
        PendingEvictions pending = new PendingEvictions();
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending;
    }

    private void evictNow(String key) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            redis.execute(EVICT, List.of(key, generationKey(key)), Long.toString(GENERATION_TTL.toMillis()));
            availability.succeeded();
        } catch (RuntimeException e) {
            availability.failed(e);
        }
    }

    /** The keys one transaction evicts once it commits. */
    private final class PendingEvictions implements TransactionSynchronization {

        private final Set<String> keys = new LinkedHashSet<>();

        SessionStateCache owner() {
            return SessionStateCache.this;
        }

        @Override
        public void afterCommit() {
            keys.forEach(SessionStateCache.this::evictNow);
        }
    }
}
