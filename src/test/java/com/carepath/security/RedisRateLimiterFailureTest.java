package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UTFDataFormatException;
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
import org.springframework.beans.factory.BeanCreationException;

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
        return new RedisRateLimiter(proxyThrowing(failure), Duration.ofSeconds(2), "t", 5, Duration.ofMinutes(1), mode);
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
                "BUSY Redis is busy running a script", "MASTERDOWN Link with MASTER is down"}) {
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
    void aCorruptedStoredStatePropagatesInBothModes() {
        // Bucket4j rethrows an IOException from deserialising stored state as an
        // IllegalStateException; that is corrupt data, not an unreachable store.
        assertPropagates(new IllegalStateException(new UTFDataFormatException("malformed")));
        assertPropagates(new RedisException("Unexpected exception while processing command",
                new IllegalStateException(new UTFDataFormatException("malformed"))));
    }

    @Test
    void anIoExceptionCountsOnlyWhenItIsTheFailureOrTheDirectCauseOfARedisException() {
        assertUnavailable(new CompletionException(new IOException("reset")));
        assertUnavailable(new RedisException("Connection closed", new IOException("reset")));
        assertPropagates(new IllegalArgumentException(new IOException("reset")));
    }

    @Test
    void rejectedCredentialsApplyTheFailModeAndLogOneDistinctErrorPerWindow() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(RedisRateLimiter.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String password = "hunter2-redis-password";
            String key = "0123456789abcdef-key-material";
            Throwable[] rejections = {
                new RedisConnectionException("Unable to connect",
                        new RedisCommandExecutionException("WRONGPASS invalid username-password pair")),
                new RedisConnectionException("Unable to connect",
                        new RedisCommandExecutionException("NOAUTH Authentication required.")),
                new RedisCommandExecutionException("NOAUTH Authentication required.")};
            for (Throwable rejection : rejections) {
                appender.list.clear();
                RedisRateLimiter closed = limiter(rejection, FailMode.CLOSED);
                RedisRateLimiter open = limiter(rejection, FailMode.OPEN);

                assertThatThrownBy(() -> closed.tryConsume(key)).isInstanceOf(RateLimitUnavailableException.class);
                assertThat(open.tryConsume(key)).isTrue();
                assertThat(open.tryConsume(key)).isTrue();

                var errors = appender.list.stream()
                        .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR).toList();
                // The two limiters share nothing here, so one ERROR each; the repeat call
                // on the same limiter inside the window adds none.
                assertThat(errors).hasSize(2);
                assertThat(errors).allSatisfy(e -> assertThat(e.getFormattedMessage())
                        .isEqualTo("Rate-limit store rejected credentials"));
                assertThat(appender.list).allSatisfy(e -> assertThat(e.getFormattedMessage())
                        .doesNotContain(key).doesNotContain(password));
            }
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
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
            throw new BeanCreationException("rateLimitProxyManager", "bean creation failed",
                    new RedisConnectionException("Unable to connect to localhost:6379"));
        };

        assertThatThrownBy(() -> new RedisRateLimiter(broken, Duration.ofSeconds(2), "t", 1, Duration.ofMinutes(1), FailMode.CLOSED)
                .tryConsume("k")).isInstanceOf(RateLimitUnavailableException.class);
        assertThat(new RedisRateLimiter(broken, Duration.ofSeconds(2), "t", 1, Duration.ofMinutes(1), FailMode.OPEN).tryConsume("k"))
                .isTrue();
    }

    // --- A0 carries (A2) -------------------------------------------------------------

    /** Bucket4j gave up on its CAS retries: the limiter cannot decide, so the fail mode applies (not a 500). */
    @Test
    void casRetriesExhausted_appliesTheFailMode() {
        assertUnavailable(io.github.bucket4j.BucketExceptions.executionException(
                new RuntimeException("Too many retries")));
    }

    /** A dead store logs one fail-open WARN per minute per bucket, not one per request. */
    @Test
    void theFailOpenWarning_isThrottled() {
        RedisRateLimiter limiter = limiter(new RedisConnectionException("down"), FailMode.OPEN);
        try (var logs = LogCapture.of(RedisRateLimiter.class)) {
            for (int i = 0; i < 20; i++) {
                assertThat(limiter.tryConsume("k")).isTrue();
            }
            assertThat(logs.warnings()).hasSize(1);
        }
    }

    /** Limiters built from one guard share one credential-error gate: one ERROR per window between them. */
    @Test
    void theSharedCredentialGate_logsOncePerWindow_acrossLimiters() {
        Supplier<ProxyManager<String>> wrongPass = proxyThrowing(
                new RedisConnectionException("auth", new RedisCommandExecutionException("WRONGPASS invalid username-password pair")));
        GuardedProxyManager guard = new GuardedProxyManager(wrongPass, Duration.ofMinutes(1));
        RedisRateLimiter first = new RedisRateLimiter(guard, "a", 5, Duration.ofMinutes(1), FailMode.OPEN);
        RedisRateLimiter second = new RedisRateLimiter(guard, "b", 5, Duration.ofMinutes(1), FailMode.OPEN);
        try (var logs = LogCapture.of(RedisRateLimiter.class)) {
            first.tryConsume("k");
            second.tryConsume("k");
            first.tryConsume("k");
            assertThat(logs.errors()).hasSize(1);
        }
    }

    /** Captures one logger's events for the duration of a test. */
    static final class LogCapture implements AutoCloseable {
        private final ch.qos.logback.classic.Logger logger;
        private final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();

        private LogCapture(Class<?> type) {
            logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(type);
            appender.start();
            logger.addAppender(appender);
        }

        static LogCapture of(Class<?> type) {
            return new LogCapture(type);
        }

        java.util.List<ch.qos.logback.classic.spi.ILoggingEvent> warnings() {
            return appender.list.stream().filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN).toList();
        }

        java.util.List<ch.qos.logback.classic.spi.ILoggingEvent> errors() {
            return appender.list.stream().filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR).toList();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }
}
