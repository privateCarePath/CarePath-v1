package com.carepath.security;

/**
 * A rate limiter: each key gets an allowance per window, and
 * {@link #tryConsume(String)} records one hit and reports whether the key is
 * still within it.
 *
 * <p>The legacy in-memory fixed-window class became this interface so the limit can
 * be shared across instances ({@link RedisRateLimiter}); the call shape is unchanged,
 * so callers port as they were. A limiter whose backing store is unreachable either
 * throws {@link RateLimitUnavailableException} (fail closed) or answers {@code true}
 * (fail open), depending on how it was built.
 */
public interface RateLimiter {

    /**
     * Records one request against {@code key} and returns {@code true} if the key
     * is still within its allowance for the current window, {@code false} if this
     * request pushes it over.
     *
     * @throws RateLimitUnavailableException if the store is unreachable and the
     *         limiter fails closed
     */
    boolean tryConsume(String key);
}
