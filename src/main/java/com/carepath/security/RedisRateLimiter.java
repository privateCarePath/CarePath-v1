package com.carepath.security;

import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A Redis-backed rate limiter shared by every application instance. Each key is
 * a Bucket4j bucket of {@code capacity} tokens refilled <em>intervally</em> (all at
 * once, every {@code window}), which mirrors the legacy fixed window: N hits per
 * window, then denied until the window rolls over. Stored under
 * {@code rl:<bucketName>:<key>}.
 *
 * <p>Callers pass keys that are already safe to store ({@link RateLimitKeys}: HMACs,
 * never a national ID). This class additionally never logs or puts a key in an
 * exception, so nothing derived from one leaves through a failure either.
 *
 * <p><b>When Redis is down</b> only connection and timeout failures from the
 * Lettuce/Bucket4j stack are caught (a bug elsewhere must stay loud). Then
 * {@link FailMode#CLOSED} throws {@link RateLimitUnavailableException} (login
 * buckets: better to refuse than to let credential stuffing through unmetered) and
 * {@link FailMode#OPEN} lets the request through and logs a WARN.
 */
public class RedisRateLimiter implements RateLimiter {

    /** What a limiter does when it cannot reach Redis. */
    public enum FailMode {
        /** Refuse: throw {@link RateLimitUnavailableException}. */
        CLOSED,
        /** Allow the request and log a WARN. */
        OPEN
    }

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final LettuceBasedProxyManager<String> proxy;
    private final String bucketName;
    private final FailMode failMode;
    private final BucketConfiguration configuration;

    public RedisRateLimiter(LettuceBasedProxyManager<String> proxy, String bucketName, int capacity,
                            Duration window, FailMode failMode) {
        if (bucketName == null || bucketName.isBlank()) {
            throw new IllegalArgumentException("bucketName is required");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        this.proxy = proxy;
        this.bucketName = bucketName;
        this.failMode = failMode == null ? FailMode.CLOSED : failMode;
        this.configuration = BucketConfiguration.builder()
                .addLimit(Bandwidth.builder().capacity(capacity).refillIntervally(capacity, window).build())
                .build();
    }

    @Override
    public boolean tryConsume(String key) {
        try {
            return proxy.builder().build("rl:" + bucketName + ":" + key, () -> configuration).tryConsume(1);
        } catch (RuntimeException e) {
            if (!isStoreUnavailable(e)) {
                throw e;
            }
            if (failMode == FailMode.CLOSED) {
                throw new RateLimitUnavailableException();
            }
            // Bucket name is a fixed label; the key and the exception detail stay out of the log.
            log.warn("Rate limit store unavailable; failing open for bucket '{}' ({})", bucketName,
                    rootCauseType(e));
            return true;
        }
    }

    /**
     * A Lettuce connection or timeout failure ({@link RedisException}: connection,
     * command-timeout and rejected-command errors), directly or as the cause of the
     * {@link CompletionException} / {@link ExecutionException} the async plumbing wraps it in.
     * Anything else is not a store failure and is not swallowed.
     */
    private static boolean isStoreUnavailable(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof RedisException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static String rootCauseType(Throwable failure) {
        Throwable t = failure;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName();
    }
}
