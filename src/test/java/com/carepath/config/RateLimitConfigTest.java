package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import com.carepath.security.CarePathSecurityProperties;
import io.lettuce.core.RedisCredentials;
import io.lettuce.core.RedisURI;

import org.junit.jupiter.api.Test;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;

/** How {@code spring.data.redis.*} maps onto the limiter's own connection. */
class RateLimitConfigTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    @Test
    void hostPortPasswordAndDatabaseAreCarriedOver() {
        DataRedisProperties props = new DataRedisProperties();
        props.setHost("redis.internal");
        props.setPort(6380);
        props.setPassword("pw");
        props.setDatabase(3);

        RedisURI uri = RateLimitConfig.redisUri(props, TIMEOUT);

        assertThat(uri.getHost()).isEqualTo("redis.internal");
        assertThat(uri.getPort()).isEqualTo(6380);
        assertThat(uri.getDatabase()).isEqualTo(3);
        assertThat(uri.isSsl()).isFalse();
        assertThat(password(uri)).isEqualTo("pw");
        assertThat(uri.getTimeout()).isEqualTo(TIMEOUT);
    }

    @Test
    void aUserNameAndPassword_areBothSent() {
        DataRedisProperties props = new DataRedisProperties();
        props.setUsername("carepath");
        props.setPassword("pw");

        RedisURI uri = RateLimitConfig.redisUri(props, TIMEOUT);

        assertThat(credentials(uri).getUsername()).isEqualTo("carepath");
        assertThat(password(uri)).isEqualTo("pw");
    }

    @Test
    void aPasswordAlone_isSentWithoutAUserName() {
        DataRedisProperties props = new DataRedisProperties();
        props.setPassword("pw");

        assertThat(credentials(RateLimitConfig.redisUri(props, TIMEOUT)).hasUsername()).isFalse();
    }

    @Test
    void sslEnabledUsesTls() {
        DataRedisProperties props = new DataRedisProperties();
        props.getSsl().setEnabled(true);

        assertThat(RateLimitConfig.redisUri(props, TIMEOUT).isSsl()).isTrue();
    }

    @Test
    void aUrlTakesPrecedence_includingRedissForTls() {
        DataRedisProperties props = new DataRedisProperties();
        props.setHost("ignored");
        props.setUrl("rediss://user:secret@cache.example:6390/2");

        RedisURI uri = RateLimitConfig.redisUri(props, TIMEOUT);

        assertThat(uri.getHost()).isEqualTo("cache.example");
        assertThat(uri.getPort()).isEqualTo(6390);
        assertThat(uri.getDatabase()).isEqualTo(2);
        assertThat(uri.isSsl()).isTrue();
        assertThat(credentials(uri).getUsername()).isEqualTo("user");
        assertThat(password(uri)).isEqualTo("secret");
        assertThat(uri.getTimeout()).isEqualTo(TIMEOUT);
    }

    @Test
    void aUrlWithoutCredentialsDoesNotPickUpThePasswordProperty() {
        DataRedisProperties props = new DataRedisProperties();
        props.setUrl("redis://cache.example:6379");
        props.setPassword("from-property");

        assertThat(credentials(RateLimitConfig.redisUri(props, TIMEOUT)).hasPassword()).isFalse();
    }

    @Test
    void aUrlWithCredentialsKeepsThemAndSslEnabledStillAppliesToPlainRedis() {
        DataRedisProperties props = new DataRedisProperties();
        props.setUrl("redis://user:secret@cache.example:6379");
        props.setPassword("from-property");
        props.getSsl().setEnabled(true);

        RedisURI uri = RateLimitConfig.redisUri(props, TIMEOUT);

        assertThat(password(uri)).isEqualTo("secret");
        assertThat(uri.isSsl()).isTrue();
    }

    @Test
    void nonPositiveTimeoutsAndBackoffAreRefusedAtStartup() {
        CarePathSecurityProperties.RateLimit limit = new CarePathSecurityProperties().getRateLimit();
        RateLimitConfig.requireValid(limit);

        limit.setRequestTimeout(Duration.ZERO);
        assertThatThrownBy(() -> RateLimitConfig.requireValid(limit))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("request-timeout");
        limit.setRequestTimeout(Duration.ofSeconds(1));

        limit.setConnectBackoff(Duration.ofMillis(-1));
        assertThatThrownBy(() -> RateLimitConfig.requireValid(limit))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("connect-backoff");
        limit.setConnectBackoff(Duration.ofSeconds(2));

        limit.setCommandTimeout(Duration.ZERO);
        assertThatThrownBy(() -> RateLimitConfig.requireValid(limit))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("command-timeout");
    }

    @Test
    void sentinelIsRefusedWithAClearMessage() {
        DataRedisProperties props = new DataRedisProperties();
        DataRedisProperties.Sentinel sentinel = new DataRedisProperties.Sentinel();
        sentinel.setMaster("mymaster");
        sentinel.setNodes(List.of("s1:26379"));
        props.setSentinel(sentinel);

        assertThatThrownBy(() -> RateLimitConfig.requireSupported(props))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("sentinel");
    }

    @Test
    void clusterIsRefusedWithAClearMessage() {
        DataRedisProperties props = new DataRedisProperties();
        DataRedisProperties.Cluster cluster = new DataRedisProperties.Cluster();
        cluster.setNodes(List.of("n1:6379"));
        props.setCluster(cluster);

        assertThatThrownBy(() -> RateLimitConfig.requireSupported(props))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("cluster");
    }

    @Test
    void aMasterWithReplicasIsRefusedWithAClearMessage() {
        DataRedisProperties props = new DataRedisProperties();
        DataRedisProperties.Masterreplica nodes = new DataRedisProperties.Masterreplica();
        nodes.setNodes(List.of("n1:6379", "n2:6379"));
        props.setMasterreplica(nodes);

        assertThatThrownBy(() -> RateLimitConfig.requireSupported(props))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("masterreplica");
    }

    @Test
    void anSslBundleIsRefusedWithAClearMessage() {
        DataRedisProperties props = new DataRedisProperties();
        props.getSsl().setEnabled(true);
        props.getSsl().setBundle("my-bundle");

        assertThatThrownBy(() -> RateLimitConfig.requireSupported(props))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ssl.bundle");
    }

    @Test
    void plainStandaloneSettingsAreAccepted() {
        RateLimitConfig.requireSupported(new DataRedisProperties());
    }

    private static RedisCredentials credentials(RedisURI uri) {
        return uri.getCredentialsProvider().resolveCredentials().block();
    }

    private static String password(RedisURI uri) {
        return new String(credentials(uri).getPassword());
    }
}
