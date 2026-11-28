package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisConnectionException;

import org.junit.jupiter.api.Test;

/** The connect backoff: one attempt per window, everyone else answers "unavailable" at once. */
class GuardedProxyManagerTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final AtomicInteger attempts = new AtomicInteger();

    @SuppressWarnings("unchecked")
    private final ProxyManager<String> proxy = org.mockito.Mockito.mock(ProxyManager.class);

    private GuardedProxyManager guard(RuntimeException failure) {
        return new GuardedProxyManager(() -> {
            attempts.incrementAndGet();
            if (failure != null) {
                throw failure;
            }
            return proxy;
        }, Duration.ofSeconds(2), now::get);
    }

    @Test
    void aFailedConnectBacksOffWithoutRetrying_thenOneRetryAfterTheWindow() {
        GuardedProxyManager guard = guard(new RedisConnectionException("refused"));

        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThat(attempts).hasValue(1);

        now.addAndGet(Duration.ofSeconds(3).toNanos());
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThat(attempts).hasValue(2);
    }

    @Test
    void theBackoffFailureIsClassifiedAsUnavailable() {
        GuardedProxyManager guard = guard(new RedisConnectionException("refused"));
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);

        assertThatThrownBy(guard::get).satisfies(e ->
                assertThat(RedisRateLimiter.classify(e)).isEqualTo(RedisRateLimiter.Failure.UNAVAILABLE));
    }

    @Test
    void aSuccessfulResolveIsCachedAndNeverBacksOff() {
        GuardedProxyManager guard = guard(null);

        assertThat(guard.get()).isSameAs(proxy);
        assertThat(guard.get()).isSameAs(proxy);
        assertThat(attempts).hasValue(1);
    }

    @Test
    void aNonStoreFailureIsNotHiddenBehindTheBackoff() {
        GuardedProxyManager guard = guard(new IllegalStateException("misconfigured"));

        assertThatThrownBy(guard::get).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(guard::get).isInstanceOf(IllegalStateException.class);
        assertThat(attempts).hasValue(2);
    }

    @Test
    void rejectedCredentialsAlsoBackOff() {
        GuardedProxyManager guard = guard(new RedisConnectionException("Unable to connect",
                new RedisCommandExecutionException("WRONGPASS invalid username-password pair")));

        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThat(attempts).hasValue(1);
    }
}
