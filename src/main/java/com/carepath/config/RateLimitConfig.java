package com.carepath.config;

import java.time.Duration;

import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.ClientAddressResolver;
import com.carepath.security.GuardedProxyManager;
import com.carepath.security.RateLimitKeys;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ClientSideConfig;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.util.StringUtils;

/**
 * Redis-backed rate limiting.
 *
 * <p>The limiter has its own Lettuce client and connection, configured from
 * {@code spring.data.redis.*} (host, port, password, database, TLS, connect timeout)
 * plus {@code carepath.security.rate-limit.command-timeout}, rather than sharing
 * Spring Data Redis's connection factory: the lookup cache wants a very short
 * timeout and silent degradation, the limiter wants a bounded timeout and an explicit
 * fail mode. While Redis is unreachable commands are rejected immediately instead
 * of queueing, so a request never waits on a dead store beyond the command timeout.
 *
 * <p>The client, connection and proxy manager beans are {@link Lazy}: nothing opens
 * a connection until a limiter is first needed, so an application start does not
 * depend on Redis being reachable at that moment. The A2 filter chooses whether
 * to resolve limiters eagerly.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CarePathSecurityProperties.class)
public class RateLimitConfig {

    private final GuardedProxyManager proxyManager;

    public RateLimitConfig(ObjectProvider<LettuceBasedProxyManager<String>> proxyManager, DataRedisProperties redis,
                           CarePathSecurityProperties properties) {
        // Fail at startup, with a clear message, rather than on the first limited request.
        requireSupported(redis);
        requireValid(properties.getRateLimit());
        // One shared guard: a single reconnect attempt per backoff window for every limiter.
        this.proxyManager = new GuardedProxyManager(proxyManager::getObject,
                properties.getRateLimit().getConnectBackoff());
    }

    /** Refuses non-positive timeouts and backoff at startup. */
    public static void requireValid(CarePathSecurityProperties.RateLimit limit) {
        requirePositive("command-timeout", limit.getCommandTimeout());
        requirePositive("request-timeout", limit.getRequestTimeout());
        requirePositive("connect-backoff", limit.getConnectBackoff());
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException("carepath.security.rate-limit." + name + " must be a positive duration");
        }
    }

    /**
     * A limiter for one bucket family, e.g. {@code limiter("login", 10, Duration.ofMinutes(1),
     * FailMode.CLOSED)}: login buckets are {@code CLOSED}, the rest {@code OPEN}.
     */
    public RateLimiter limiter(String bucketName, int capacity, Duration window, FailMode failMode) {
        // Resolved per call inside the limiter's guarded block: building a limiter never
        // connects, and an unreachable Redis at first use maps to the bucket's fail mode.
        return new RedisRateLimiter(proxyManager, bucketName, capacity, window, failMode);
    }

    @Bean
    ClientAddressResolver clientAddressResolver(CarePathSecurityProperties properties) {
        CarePathSecurityProperties.Cloudflare cloudflare = properties.getCloudflare();
        return new ClientAddressResolver(cloudflare.isEnabled(), cloudflare.getIpRanges());
    }

    @Bean
    RateLimitKeys rateLimitKeys(CarePathSecurityProperties properties, ClientAddressResolver resolver) {
        return new RateLimitKeys(properties.getRateLimit().getKeySecret(), resolver);
    }

    @Bean(destroyMethod = "shutdown")
    @Lazy
    RedisClient rateLimitRedisClient(DataRedisProperties redis, CarePathSecurityProperties properties) {
        Duration connectTimeout = redis.getConnectTimeout() != null ? redis.getConnectTimeout()
                : Duration.ofMillis(500);
        return newClient(redisUri(redis, properties.getRateLimit().getCommandTimeout()), connectTimeout);
    }

    @Bean(destroyMethod = "close")
    @Lazy
    StatefulRedisConnection<String, byte[]> rateLimitRedisConnection(RedisClient rateLimitRedisClient) {
        return connect(rateLimitRedisClient);
    }

    @Bean
    @Lazy
    LettuceBasedProxyManager<String> rateLimitProxyManager(
            StatefulRedisConnection<String, byte[]> rateLimitRedisConnection,
            CarePathSecurityProperties properties) {
        return proxyManager(rateLimitRedisConnection, properties.getRateLimit().getRequestTimeout());
    }

    /**
     * Refuses Redis topologies and TLS setups the limiter's own connection does not
     * implement, so a deployment that configures one fails at startup rather than
     * silently limiting against the wrong (or an insecure) connection.
     */
    public static void requireSupported(DataRedisProperties redis) {
        if (redis.getSentinel() != null) {
            throw new IllegalStateException("Rate limiting does not support spring.data.redis.sentinel; "
                    + "use a standalone Redis (host/port or url) or extend RateLimitConfig");
        }
        if (redis.getCluster() != null) {
            throw new IllegalStateException("Rate limiting does not support spring.data.redis.cluster; "
                    + "use a standalone Redis (host/port or url) or extend RateLimitConfig");
        }
        if (redis.getMasterreplica() != null) {
            throw new IllegalStateException("Rate limiting does not support spring.data.redis.masterreplica; "
                    + "use a standalone Redis (host/port or url) or extend RateLimitConfig");
        }
        if (StringUtils.hasText(redis.getSsl().getBundle())) {
            throw new IllegalStateException("Rate limiting does not support spring.data.redis.ssl.bundle; "
                    + "use ssl.enabled (JVM trust store) or a rediss:// url, or extend RateLimitConfig");
        }
    }

    /**
     * The connection URI for {@code redis} with {@code commandTimeout} as the command
     * timeout. A {@code spring.data.redis.url} ({@code redis://} or {@code rediss://}
     * for TLS) takes precedence over host, port, user, password, database and
     * {@code ssl.enabled}, as in Spring Data Redis.
     */
    public static RedisURI redisUri(DataRedisProperties redis, Duration commandTimeout) {
        requireSupported(redis);
        RedisURI uri;
        if (StringUtils.hasText(redis.getUrl())) {
            // Credentials come from the url only (Spring semantics); a separate password
            // property is never injected into it.
            uri = RedisURI.create(redis.getUrl());
            if (redis.getSsl().isEnabled()) {
                uri.setSsl(true);
            }
        } else {
            uri = RedisURI.builder()
                    .withHost(redis.getHost())
                    .withPort(redis.getPort())
                    .withDatabase(redis.getDatabase())
                    .withSsl(redis.getSsl().isEnabled())
                    .build();
            if (StringUtils.hasText(redis.getPassword())) {
                if (StringUtils.hasText(redis.getUsername())) {
                    uri.setAuthentication(redis.getUsername(), redis.getPassword());
                } else {
                    uri.setAuthentication(redis.getPassword());
                }
            }
        }
        uri.setTimeout(commandTimeout);
        return uri;
    }

    /**
     * A client that fails fast: commands are rejected while disconnected, the
     * connect timeout is bounded, and every command is timed out at the URI's
     * command timeout.
     */
    public static RedisClient newClient(RedisURI uri) {
        return newClient(uri, Duration.ofMillis(500));
    }

    /** As {@link #newClient(RedisURI)}, with an explicit TCP connect timeout. */
    public static RedisClient newClient(RedisURI uri, Duration connectTimeout) {
        RedisClient client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder()
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
                .timeoutOptions(TimeoutOptions.enabled(uri.getTimeout()))
                .build());
        return client;
    }

    /** A {@code String}-key, {@code byte[]}-value connection, the shape Bucket4j needs. */
    public static StatefulRedisConnection<String, byte[]> connect(RedisClient client) {
        return client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
    }

    /**
     * Bucket4j on {@code connection}. A bucket's Redis key expires once it has had
     * time to refill completely, so idle keys do not accumulate. {@code requestTimeout}
     * caps the total time of one bucket operation, retries included; past it Bucket4j
     * throws a {@code TimeoutException}, which the limiter treats as "unavailable".
     */
    public static LettuceBasedProxyManager<String> proxyManager(StatefulRedisConnection<String, byte[]> connection,
                                                                Duration requestTimeout) {
        return LettuceBasedProxyManager.builderFor(connection)
                .withExpirationStrategy(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(30)))
                .withClientSideConfig(ClientSideConfig.getDefault().withRequestTimeout(requestTimeout))
                .build();
    }

    /** As above with the default one-second request timeout. */
    public static LettuceBasedProxyManager<String> proxyManager(StatefulRedisConnection<String, byte[]> connection) {
        return proxyManager(connection, Duration.ofSeconds(1));
    }
}
