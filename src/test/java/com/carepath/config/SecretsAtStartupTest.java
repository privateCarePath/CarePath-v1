package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * The missing-secrets check runs when the application starts (BOOT-1).
 *
 * <p>{@link RequiredSecretsEnvironmentPostProcessorTest} calls the check itself, so it passes even when
 * nothing registers the check. Spring Boot finds it by a class name in {@code META-INF/spring.factories}
 * that Spring Boot 4 changed, and a name it doesn't know is skipped without a word.
 * {@link ProductionLoggingGuardTest#prodWithQuietLogging_starts} is the other half: with every secret, it starts.
 */
class SecretsAtStartupTest {

    @AfterEach
    void restoreDevLogging() {
        ProductionLoggingGuardTest.putDevLoggingBack();
    }

    private static final Map<String, Object> EVERY_SECRET = Map.of(
            "carepath.security.jwt.secret", "startup-test-jwt-secret-0123456789abcdef",
            "carepath.security.national-id-pepper", "startup-test-pepper-0123456789abcdefghij",
            "spring.datasource.password", "startup-test-db",
            "carepath.actuator.password", "startup-test-actuator",
            "carepath.security.rate-limit.key-secret", "startup-test-rate-limit-key-0123456789abcdef",
            "spring.data.redis.password", "startup-test-redis",
            "server.tomcat.remoteip.internal-proxies", "172\\.30\\.0\\.10");

    @Test
    void prodWithoutASecret_refusesToStart() {
        Map<String, Object> secrets = new HashMap<>(EVERY_SECRET);
        secrets.put("carepath.security.jwt.secret", "");

        assertThatThrownBy(() -> boot(secrets).close())
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }

    private static ConfigurableApplicationContext boot(Map<String, Object> secrets) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles("prod");
        environment.getPropertySources().addFirst(new MapPropertySource("startupTestSecrets", secrets));
        return new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .logStartupInfo(false)
                .run();
    }
}
