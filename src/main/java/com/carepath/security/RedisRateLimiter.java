package com.carepath.security;

import java.time.Duration;
import java.io.IOException;
import java.util.function.Supplier;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.TimeoutException;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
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
 * <p><b>When Redis is down</b> only connection and timeout failures are treated as
 * "unavailable" (see {@link #isStoreUnavailable}); a server error reply such as
 * WRONGTYPE, a script error, or any wrapped non-Redis cause is a bug or
 * misconfiguration and propagates in both modes. Resolving the proxy manager (which
 * connects on first use) is inside the guarded block too. Then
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

    private final Supplier<? extends ProxyManager<String>> proxy;
    private final String bucketName;
    private final FailMode failMode;
    private final BucketConfiguration configuration;

    public RedisRateLimiter(LettuceBasedProxyManager<String> proxy, String bucketName, int capacity,
                            Duration window, FailMode failMode) {
        this(() -> proxy, bucketName, capacity, window, failMode);
    }

    /**
     * @param proxy resolved on every call, inside the guarded block, so a store that is
     *        unreachable at first use maps to the fail mode instead of failing construction
     */
    public RedisRateLimiter(Supplier<? extends ProxyManager<String>> proxy, String bucketName, int capacity,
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
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key is required");
        }
        try {
            return proxy.get().builder().build("rl:" + bucketName + ":" + key, () -> configuration).tryConsume(1);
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
     * Whether {@code failure} means the store cannot be reached, as opposed to a bug
     * or misconfiguration. Walks the cause chain and decides on the first
     * recognisable link:
     * <ul>
     *   <li>unavailable: {@link RedisConnectionException}, {@link RedisCommandTimeoutException},
     *       Bucket4j's {@link TimeoutException}, an {@link IOException}, a plain
     *       {@link RedisException} with no cause (Lettuce's "not connected, commands rejected"),
     *       and server replies LOADING, BUSY, MASTERDOWN, NOAUTH;</li>
     *   <li>not unavailable, stop: any other {@link RedisCommandExecutionException}
     *       (WRONGTYPE, ERR, OOM, READONLY, ...);</li>
     *   <li>otherwise keep walking through wrappers ({@code CompletionException},
     *       Bucket4j's "unexpected exception" {@link RedisException}, bean-creation
     *       errors); a chain that ends without a match is not a store failure.</li>
     * </ul>
     */
    static boolean isStoreUnavailable(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof RedisConnectionException || t instanceof RedisCommandTimeoutException
                    || t instanceof TimeoutException || t instanceof IOException) {
                return true;
            }
            if (t instanceof RedisCommandExecutionException) {
                return isTransientServerState(t.getMessage());
            }
            if (t instanceof RedisException && t.getCause() == null) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTransientServerState(String reply) {
        if (reply == null) {
            return false;
        }
        for (String state : new String[] {"LOADING", "BUSY", "MASTERDOWN", "NOAUTH"}) {
            if (reply.startsWith(state)) {
                return true;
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
