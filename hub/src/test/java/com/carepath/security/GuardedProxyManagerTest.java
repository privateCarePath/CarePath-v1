package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    void aCallerThatReadNoBackoffBeforeTheFailure_doesNotRetryAfterWinningTheLock() throws Exception {
        CountDownLatch loserReadRetryAfter = new CountDownLatch(1);
        CountDownLatch releaseLoser = new CountDownLatch(1);
        AtomicReference<Thread> loserRef = new AtomicReference<>();
        // The loser's first clock read happens right after it read retryAfter==0: park it there.
        GuardedProxyManager guard = new GuardedProxyManager(() -> {
            attempts.incrementAndGet();
            throw new RedisConnectionException("refused");
        }, Duration.ofSeconds(2), () -> {
            if (Thread.currentThread() == loserRef.get() && loserReadRetryAfter.getCount() > 0) {
                loserReadRetryAfter.countDown();
                try {
                    releaseLoser.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return now.get();
        });
        AtomicReference<Throwable> loserFailure = new AtomicReference<>();
        Thread loser = new Thread(() -> {
            try {
                guard.get();
            } catch (Throwable t) {
                loserFailure.set(t);
            }
        });
        loserRef.set(loser);
        loser.start();
        assertThat(loserReadRetryAfter.await(10, TimeUnit.SECONDS)).isTrue();

        // The winner now fails its connect and starts the backoff, then releases the lock.
        assertThatThrownBy(guard::get).isInstanceOf(RedisConnectionException.class);
        assertThat(attempts).hasValue(1);

        releaseLoser.countDown();
        loser.join(10_000);

        assertThat(loserFailure.get()).isInstanceOf(RedisConnectionException.class)
                .hasMessageContaining("backing off");
        assertThat(attempts).hasValue(1);
    }
}
