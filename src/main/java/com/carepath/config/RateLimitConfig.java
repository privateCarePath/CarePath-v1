package com.carepath.config;

import java.time.Duration;

import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.ClientAddressResolver;
import com.carepath.security.RateLimitKeys;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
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
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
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

    private final ObjectProvider<LettuceBasedProxyManager<String>> proxyManager;

    public RateLimitConfig(ObjectProvider<LettuceBasedProxyManager<String>> proxyManager) {
        this.proxyManager = proxyManager;
    }

    /**
     * A limiter for one bucket family, e.g. {@code limiter("login", 10, Duration.ofMinutes(1),
     * FailMode.CLOSED)}: login buckets are {@code CLOSED}, the rest {@code OPEN}.
     */
    public RateLimiter limiter(String bucketName, int capacity, Duration window, FailMode failMode) {
        return new RedisRateLimiter(proxyManager.getObject(), bucketName, capacity, window, failMode);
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
    RedisClient rateLimitRedisClient(RedisProperties redis, CarePathSecurityProperties properties) {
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
            StatefulRedisConnection<String, byte[]> rateLimitRedisConnection) {
        return proxyManager(rateLimitRedisConnection);
    }

    /** The connection URI for {@code redis} with {@code commandTimeout} as the command timeout. */
    public static RedisURI redisUri(RedisProperties redis, Duration commandTimeout) {
        RedisURI.Builder builder = RedisURI.builder()
                .withHost(redis.getHost())
                .withPort(redis.getPort())
                .withDatabase(redis.getDatabase())
                .withSsl(redis.getSsl().isEnabled())
                .withTimeout(commandTimeout);
        if (StringUtils.hasText(redis.getPassword())) {
            if (StringUtils.hasText(redis.getUsername())) {
                builder.withAuthentication(redis.getUsername(), redis.getPassword().toCharArray());
            } else {
                builder.withPassword(redis.getPassword().toCharArray());
            }
        }
        return builder.build();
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
     * time to refill completely, so idle keys do not accumulate.
     */
    public static LettuceBasedProxyManager<String> proxyManager(StatefulRedisConnection<String, byte[]> connection) {
        return LettuceBasedProxyManager.builderFor(connection)
                .withExpirationStrategy(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(30)))
                .build();
    }
}
