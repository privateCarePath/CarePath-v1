package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

import com.carepath.security.RedisRateLimiter.FailMode;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.distributed.proxy.RemoteBucketBuilder;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

/**
 * Which failures count as "the store is unavailable" (fail mode applies) and which
 * are bugs or misconfiguration that must propagate in both modes — an OPEN bucket
 * must not turn a programming error into a silent allow.
 */
class RedisRateLimiterFailureTest {

    @SuppressWarnings("unchecked")
    private static Supplier<ProxyManager<String>> proxyThrowing(Throwable failure) {
        ProxyManager<String> proxy = mock(ProxyManager.class);
        RemoteBucketBuilder<String> builder = mock(RemoteBucketBuilder.class);
        BucketProxy bucket = mock(BucketProxy.class);
        when(proxy.builder()).thenReturn(builder);
        when(builder.build(anyString(), ArgumentMatchers.<Supplier<BucketConfiguration>>any())).thenReturn(bucket);
        when(bucket.tryConsume(1)).thenAnswer(invocation -> {
            throw failure;
        });
        return () -> proxy;
    }

    private static RedisRateLimiter limiter(Throwable failure, FailMode mode) {
        return new RedisRateLimiter(proxyThrowing(failure), "t", 5, Duration.ofMinutes(1), mode);
    }

    private static void assertUnavailable(Throwable failure) {
        assertThatThrownBy(() -> limiter(failure, FailMode.CLOSED).tryConsume("k"))
                .isInstanceOf(RateLimitUnavailableException.class);
        assertThat(limiter(failure, FailMode.OPEN).tryConsume("k")).isTrue();
    }

    private static void assertPropagates(Throwable failure) {
        for (FailMode mode : FailMode.values()) {
            assertThatThrownBy(() -> limiter(failure, mode).tryConsume("k"))
                    .as(mode.name()).isSameAs(failure);
        }
    }

    @Test
    void connectionTimeoutAndRejectedCommandFailuresApplyTheFailMode() {
        assertUnavailable(new RedisConnectionException("refused"));
        assertUnavailable(new RedisCommandTimeoutException("timed out"));
        assertUnavailable(new RedisException("Currently not connected. Commands are rejected."));
        assertUnavailable(new RedisException("Connection closed", new IOException("reset")));
        assertUnavailable(new io.github.bucket4j.TimeoutException("too slow", 1_000_000L, 2_000_000L));
        assertUnavailable(new CompletionException(new RedisConnectionException("refused")));
    }

    @Test
    void transientServerStatesApplyTheFailMode() {
        for (String reply : new String[] {"LOADING Redis is loading the dataset in memory",
                "BUSY Redis is busy running a script", "MASTERDOWN Link with MASTER is down",
                "NOAUTH Authentication required."}) {
            assertUnavailable(new RedisCommandExecutionException(reply));
        }
    }

    @Test
    void aWrongTypeReplyPropagatesInBothModes() {
        assertPropagates(new RedisCommandExecutionException(
                "WRONGTYPE Operation against a key holding the wrong kind of value"));
    }

    @Test
    void otherServerErrorsPropagateInBothModes() {
        assertPropagates(new RedisCommandExecutionException("ERR Error running script"));
        assertPropagates(new RedisCommandExecutionException("OOM command not allowed when used memory > 'maxmemory'"));
        assertPropagates(new RedisCommandExecutionException("READONLY You can't write against a read only replica."));
    }

    @Test
    void aWrappedNonRedisCausePropagatesInBothModes() {
        // Bucket4j's Lettuce manager wraps any unexpected cause in a RedisException.
        assertPropagates(new RedisException("Unexpected exception while processing command",
                new IllegalStateException("bug")));
        assertPropagates(new CompletionException(new IllegalStateException("bug")));
        assertPropagates(new IllegalArgumentException("bug"));
    }

    @Test
    void aNullOrBlankKeyIsRejected() {
        RedisRateLimiter limiter = limiter(new RedisConnectionException("unused"), FailMode.OPEN);

        assertThatThrownBy(() -> limiter.tryConsume(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryConsume("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryConsume("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aProxyManagerThatCannotBeResolvedAppliesTheFailMode() {
        Supplier<ProxyManager<String>> broken = () -> {
            throw new IllegalStateException("bean creation failed",
                    new RedisConnectionException("Unable to connect to localhost:6379"));
        };

        assertThatThrownBy(() -> new RedisRateLimiter(broken, "t", 1, Duration.ofMinutes(1), FailMode.CLOSED)
                .tryConsume("k")).isInstanceOf(RateLimitUnavailableException.class);
        assertThat(new RedisRateLimiter(broken, "t", 1, Duration.ofMinutes(1), FailMode.OPEN).tryConsume("k"))
                .isTrue();
    }
}
