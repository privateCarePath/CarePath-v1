package com.carepath.cache;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;

/**
 * The outage handling every Redis-backed cache here shares: a failure is logged
 * once (with a recovery line when Redis answers again), reported to the cache's
 * own metric, and — when a back-off is configured — makes the cache skip Redis
 * for that long, so an outage does not add a failed round trip to every request.
 *
 * <p>The callers' contract is unchanged by any of this: an unavailable cache is a
 * miss, and the caller goes to the database.
 */
final class RedisAvailability {

    private final Logger log;
    private final String name;
    private final String fallback;
    private final long backoffNanos;
    private final Runnable onFailure;

    private final AtomicBoolean degraded = new AtomicBoolean(false);
    /** {@link System#nanoTime()} until which Redis is skipped; starts in the past. */
    private final AtomicLong skipUntil = new AtomicLong(System.nanoTime());

    /**
     * @param name      what the log lines call the cache, e.g. "Patient lookup cache"
     * @param fallback  what happens instead while it is down, for the warning
     * @param backoff   how long to skip Redis after a failure; zero to keep trying
     * @param onFailure called on every failure, e.g. to count it in a metric
     */
    RedisAvailability(Logger log, String name, String fallback, Duration backoff, Runnable onFailure) {
        this.log = log;
        this.name = name;
        this.fallback = fallback;
        this.backoffNanos = backoff.toNanos();
        this.onFailure = onFailure;
    }

    /** Whether to try Redis now: false only while a back-off from a failure is running. */
    boolean shouldTry() {
        return System.nanoTime() - skipUntil.get() >= 0;
    }

    void succeeded() {
        if (degraded.compareAndSet(true, false)) {
            log.info("{} is reachable again", name);
        }
    }

    void failed(RuntimeException e) {
        onFailure.run();
        if (backoffNanos > 0) {
            skipUntil.set(System.nanoTime() + backoffNanos);
        }
        if (degraded.compareAndSet(false, true)) {
            log.warn("{} is unavailable ({}); {}", name, e.getClass().getSimpleName(), fallback);
        } else {
            log.debug("{} still unavailable ({})", name, e.getClass().getSimpleName());
        }
    }
}
