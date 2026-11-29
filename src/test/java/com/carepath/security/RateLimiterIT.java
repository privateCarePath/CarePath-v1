package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import com.carepath.config.RateLimitConfig;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The fixed-window limiter contract (capacity per window, independent keys, the
 * window resetting), now against the Redis-backed implementation on the shared
 * Testcontainers Redis. Renamed from the legacy {@code RateLimiterTest} because it
 * needs a real Redis. Bucket names are unique per test so runs never share state.
 */
class RateLimiterIT extends IntegrationTest {

    @Autowired
    private RateLimitConfig rateLimitConfig;

    private RateLimiter limiter(int capacity, Duration window) {
        return rateLimitConfig.limiter("it-" + UUID.randomUUID(), capacity, window, FailMode.CLOSED);
    }

    @Test
    void allowsUpToCapacity_thenDenies() {
        RateLimiter limiter = limiter(3, Duration.ofMinutes(1));

        assertThat(limiter.tryConsume("k")).isTrue();
        assertThat(limiter.tryConsume("k")).isTrue();
        assertThat(limiter.tryConsume("k")).isTrue();
        assertThat(limiter.tryConsume("k")).isFalse();
        assertThat(limiter.tryConsume("k")).isFalse();
    }

    @Test
    void keysAreIndependent() {
        RateLimiter limiter = limiter(1, Duration.ofMinutes(1));

        assertThat(limiter.tryConsume("a")).isTrue();
        assertThat(limiter.tryConsume("b")).isTrue();
        assertThat(limiter.tryConsume("a")).isFalse();
        assertThat(limiter.tryConsume("b")).isFalse();
    }

    @Test
    void windowResetsAfterItElapses() throws InterruptedException {
        // Legacy used a 40 ms window; a Redis round trip needs more headroom so the
        // second consume still lands inside the first window.
        RateLimiter limiter = limiter(1, Duration.ofMillis(400));

        assertThat(limiter.tryConsume("k")).isTrue();
        assertThat(limiter.tryConsume("k")).isFalse();
        Thread.sleep(600);
        // A new window: the allowance is available again.
        assertThat(limiter.tryConsume("k")).isTrue();
    }
}
