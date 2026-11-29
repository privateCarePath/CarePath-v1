package com.carepath.security;

/**
 * Thrown when the rate limiter cannot decide because its backing store (Redis)
 * is unreachable. Rate limiting fails closed: the request is refused with a 503
 * {@code RATE_LIMIT_UNAVAILABLE} rather than let through unmetered. Carries a
 * fixed message and no cause detail, so nothing about the failed request or the
 * store can reach a response or a log through it.
 */
public class RateLimitUnavailableException extends RuntimeException {

    public RateLimitUnavailableException() {
        super("Rate limiting is unavailable");
    }
}
