package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.config.RateLimitConfig;
import com.carepath.security.RedisRateLimiter.FailMode;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;

import org.junit.jupiter.api.Test;

/**
 * Cold-start against a blackholed Redis: concurrent callers must not queue behind
 * serialized connect attempts (each costs the connect timeout). One thread tries; the
 * rest apply the fail mode at once. No Redis is needed: 10.255.255.1 is non-routable.
 */
class RedisRateLimiterBackoffIT {

    @Test
    void twentyConcurrentCallsAgainstAnUnreachableRedis_finishQuicklyWithTheFailMode() throws Exception {
        RedisURI uri = RedisURI.builder().withHost("10.255.255.1").withPort(6379)
                .withTimeout(Duration.ofMillis(500)).build();
        RedisClient client = RateLimitConfig.newClient(uri, Duration.ofMillis(500));
        AtomicInteger connectAttempts = new AtomicInteger();
        // Serialised like Spring's singleton creation lock, which is what made N callers wait N times.
        Object singletonLock = new Object();
        GuardedProxyManager guard = new GuardedProxyManager(() -> {
            synchronized (singletonLock) {
                connectAttempts.incrementAndGet();
                return RateLimitConfig.proxyManager(RateLimitConfig.connect(client));
            }
        }, Duration.ofSeconds(30)); // long enough that exactly one attempt is guaranteed
        RateLimiter closed = new RedisRateLimiter(guard, "cold-closed", 5, Duration.ofMinutes(1), FailMode.CLOSED);
        RateLimiter open = new RedisRateLimiter(guard, "cold-open", 5, Duration.ofMinutes(1), FailMode.OPEN);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        List<Duration> durations = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                boolean useOpen = i % 2 == 0;
                Callable<Boolean> call = () -> {
                    start.await();
                    long begun = System.nanoTime();
                    try {
                        if (useOpen) {
                            return open.tryConsume("k");
                        }
                        try {
                            closed.tryConsume("k");
                            return true;
                        } catch (RateLimitUnavailableException e) {
                            return false;
                        }
                    } finally {
                        durations.add(Duration.ofNanos(System.nanoTime() - begun));
                    }
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (int i = 0; i < threads; i++) {
                boolean useOpen = i % 2 == 0;
                // OPEN calls return true; CLOSED calls throw (reported here as false).
                assertThat(results.get(i).get(5, TimeUnit.SECONDS)).isEqualTo(useOpen);
            }
            // Per-call bound on the losers: the winner's first connect may be slow (cold class
            // loading), so every call but the slowest one (the winner) must return within 1s.
            List<Duration> sorted = durations.stream().sorted().toList();
            assertThat(sorted).hasSize(threads);
            assertThat(sorted.get(threads - 2)).isLessThan(Duration.ofSeconds(1));
            assertThat(connectAttempts).hasValue(1);
        } finally {
            pool.shutdownNow();
            client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
        }
    }
}
