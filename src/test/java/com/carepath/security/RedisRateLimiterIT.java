package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.carepath.config.RateLimitConfig;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.web.GlobalExceptionHandler;
import com.carepath.web.dto.ErrorResponse;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.GenericContainer;

import com.carepath.support.IntegrationTest;

/**
 * {@link RedisRateLimiter} against real Redis: the limit is global across
 * instances, a dead Redis is handled per fail mode, and the fail-closed outcome
 * renders as a 503 {@code RATE_LIMIT_UNAVAILABLE}.
 */
class RedisRateLimiterIT extends IntegrationTest {

    @Value("${spring.data.redis.host}")
    private String redisHost;

    @Value("${spring.data.redis.port}")
    private int redisPort;

    @Autowired
    private GlobalExceptionHandler exceptionHandler;

    private final Logger limiterLogger = (Logger) LoggerFactory.getLogger(RedisRateLimiter.class);
    private ListAppender<ILoggingEvent> appender;

    @AfterEach
    void detachAppender() {
        if (appender != null) {
            limiterLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void limitIsSharedAcrossTwoInstances() {
        String bucket = "it-shared-" + UUID.randomUUID();
        DataRedisProperties props = redisProperties(redisHost, redisPort, REDIS_PASSWORD);
        try (Node a = new Node(props); Node b = new Node(props)) {
            RateLimiter first = a.limiter(bucket, 5, FailMode.CLOSED);
            RateLimiter second = b.limiter(bucket, 5, FailMode.CLOSED);

            for (int i = 0; i < 3; i++) {
                assertThat(first.tryConsume("k")).isTrue();
            }
            for (int i = 0; i < 2; i++) {
                assertThat(second.tryConsume("k")).isTrue();
            }
            // The sixth hit overall, whichever node it lands on, is over the limit.
            assertThat(second.tryConsume("k")).isFalse();
            assertThat(first.tryConsume("k")).isFalse();
        }
    }

    @Test
    void loginBucketFailsClosedWhenRedisDown() {
        // A container of its own: the shared one backs every other test and must stay up.
        try (GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
                .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
                .withExposedPorts(6379)) {
            redis.start();
            DataRedisProperties props = redisProperties(redis.getHost(), redis.getMappedPort(6379), REDIS_PASSWORD);
            try (Node node = new Node(props)) {
                String bucket = "it-down-" + UUID.randomUUID();
                RateLimiter closed = node.limiter(bucket, 5, FailMode.CLOSED);
                RateLimiter open = node.limiter(bucket + "-open", 5, FailMode.OPEN);
                assertThat(closed.tryConsume("k")).isTrue();
                assertThat(open.tryConsume("k")).isTrue();

                redis.stop();

                ListAppender<ILoggingEvent> logs = captureLimiterLogs();
                String secretKey = "0123456789abcdef-secret-key-material";
                long started = System.nanoTime();
                assertThatThrownBy(() -> closed.tryConsume(secretKey))
                        .isInstanceOf(RateLimitUnavailableException.class)
                        .hasMessageNotContaining(secretKey);
                assertThat(open.tryConsume(secretKey)).isTrue();
                // The short command timeout keeps a dead Redis from hanging the caller.
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));

                assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
                assertThat(logs.list).allSatisfy(event ->
                        assertThat(event.getFormattedMessage()).doesNotContain(secretKey));
            }
        }
    }

    @Test
    void unavailableMapsTo503() {
        // A real failed-closed decision, then through the real exception handler.
        try (GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)) {
            redis.start();
            DataRedisProperties props = redisProperties(redis.getHost(), redis.getMappedPort(6379), null);
            try (Node node = new Node(props)) {
                RateLimiter closed = node.limiter("it-503-" + UUID.randomUUID(), 5, FailMode.CLOSED);
                redis.stop();

                RateLimitUnavailableException failure = null;
                try {
                    closed.tryConsume("k");
                } catch (RateLimitUnavailableException e) {
                    failure = e;
                }
                assertThat(failure).isNotNull();

                ResponseEntity<ErrorResponse> response = exceptionHandler.handleRateLimitUnavailable(failure);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(response.getBody()).isNotNull();
                assertThat(response.getBody().code()).isEqualTo("RATE_LIMIT_UNAVAILABLE");
                assertThat(response.getBody().status()).isEqualTo(503);
            }
        }
    }

    @Test
    void aRedisThatIsAlreadyDownBeforeFirstUse_appliesTheFailMode() {
        // Stopped before the limiter's connection is ever opened: building must not
        // throw, and the first use maps to the fail mode within the timeout bound.
        String key = "0123456789abcdef-secret-key-material";
        try (GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)) {
            redis.start();
            DataRedisProperties props = redisProperties(redis.getHost(), redis.getMappedPort(6379), null);
            redis.stop();

            RedisClient client = RateLimitConfig.newClient(RateLimitConfig.redisUri(props, Duration.ofMillis(500)));
            try {
                java.util.function.Supplier<LettuceBasedProxyManager<String>> lazy = () ->
                        RateLimitConfig.proxyManager(RateLimitConfig.connect(client), Duration.ofSeconds(1));
                String bucket = "it-cold-" + UUID.randomUUID();
                RateLimiter closed = new RedisRateLimiter(lazy, Duration.ofSeconds(2), bucket, 5, Duration.ofMinutes(1), FailMode.CLOSED);
                RateLimiter open = new RedisRateLimiter(lazy, Duration.ofSeconds(2), bucket + "-open", 5, Duration.ofMinutes(1),
                        FailMode.OPEN);

                long started = System.nanoTime();
                assertThatThrownBy(() -> closed.tryConsume(key)).isInstanceOf(RateLimitUnavailableException.class);
                assertThat(open.tryConsume(key)).isTrue();
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            } finally {
                client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
            }
        }
    }

    private ListAppender<ILoggingEvent> captureLimiterLogs() {
        appender = new ListAppender<>();
        appender.start();
        limiterLogger.addAppender(appender);
        return appender;
    }

    private static DataRedisProperties redisProperties(String host, int port, String password) {
        DataRedisProperties props = new DataRedisProperties();
        props.setHost(host);
        props.setPort(port);
        props.setPassword(password);
        return props;
    }

    /** One application node's limiter plumbing: its own client, connection and proxy manager. */
    private static final class Node implements AutoCloseable {

        private final RedisClient client;
        private final StatefulRedisConnection<String, byte[]> connection;
        private final LettuceBasedProxyManager<String> proxy;

        Node(DataRedisProperties props) {
            this.client = RateLimitConfig.newClient(RateLimitConfig.redisUri(props, Duration.ofMillis(500)));
            this.connection = RateLimitConfig.connect(client);
            this.proxy = RateLimitConfig.proxyManager(connection);
        }

        RateLimiter limiter(String bucket, int capacity, FailMode mode) {
            return new RedisRateLimiter(proxy, Duration.ofSeconds(2), bucket, capacity, Duration.ofMinutes(1), mode);
        }

        @Override
        public void close() {
            try {
                connection.close();
            } finally {
                client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
            }
        }
    }
}
