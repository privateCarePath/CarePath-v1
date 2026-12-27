package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

/**
 * {@link ProductionLoggingGuard}: a real environment with body-logging levels does
 * not start, however the level was set.
 *
 * <p>The boot tests run a real {@link org.springframework.boot.SpringApplication}
 * under the prod profile, so the levels come from Spring Boot's own logging
 * setup — including environment-variable binding — not from a stub. Logback is
 * global to the JVM, so each test puts dev logging back afterwards.
 */
class ProductionLoggingGuardTest {

    @AfterEach
    void restoreDevLogging() {
        putDevLoggingBack();
    }

    static void putDevLoggingBack() {
        LoggingSystem system = LoggingSystem.get(ProductionLoggingGuardTest.class.getClassLoader());
        for (String logger : ProductionLoggingGuard.BODY_LOGGERS) {
            system.setLogLevel(logger, null);
        }
        system.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.INFO);
        StandardEnvironment dev = new StandardEnvironment();
        dev.setActiveProfiles("dev");
        system.cleanUp();
        system.beforeInitialize();
        system.initialize(new LoggingInitializationContext(dev), null, null);
    }

    // ------------------------------------------------------------------
    // The rule itself
    // ------------------------------------------------------------------

    @Test
    void quietLoggersAndNoRequestDetailsArePermitted() {
        assertThat(ProductionLoggingGuard.problems(new MockEnvironment(), logger -> false)).isEmpty();
    }

    @Test
    void anyBodyLoggerAtDebugIsRefused_byName() {
        Set<String> debug = Set.of("org.springframework.web.servlet.mvc.method.annotation"
                + ".ExceptionHandlerExceptionResolver");

        List<String> problems = ProductionLoggingGuard.problems(new MockEnvironment(), debug::contains);

        assertThat(problems).singleElement().asString().contains("ExceptionHandlerExceptionResolver");
    }

    @Test
    void requestDetailLoggingIsRefused_alsoWhenItComesFromAnEnvironmentVariable() {
        MockEnvironment yaml = new MockEnvironment().withProperty("spring.mvc.log-request-details", "true");
        assertThat(ProductionLoggingGuard.problems(yaml, logger -> false))
                .singleElement().asString().contains("spring.mvc.log-request-details");

        StandardEnvironment fromEnv = new StandardEnvironment();
        replaceSystemEnvironment(fromEnv, Map.of("SPRING_CODEC_LOG_REQUEST_DETAILS", "TRUE"));
        assertThat(ProductionLoggingGuard.problems(fromEnv, logger -> false))
                .singleElement().asString().contains("spring.codec.log-request-details");
    }

    // ------------------------------------------------------------------
    // Real boots under the prod profile
    // ------------------------------------------------------------------

    @Test
    void prodWithWebDebugFromAnEnvironmentVariable_refusesToStart() {
        StandardEnvironment environment = prodEnvironment();
        replaceSystemEnvironment(environment, Map.of("LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB", "DEBUG"));

        assertThatThrownBy(() -> boot(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refusing to start")
                .hasMessageContaining("org.springframework.web.servlet.mvc.method.annotation"
                        + ".ExceptionHandlerExceptionResolver");
    }

    @Test
    void prodWithTheWebLogGroupAtTrace_refusesToStart() {
        StandardEnvironment environment = prodEnvironment();
        replaceSystemEnvironment(environment, Map.of("LOGGING_LEVEL_WEB", "TRACE"));

        // application-prod.yml pins org.springframework.web itself to WARN, and a
        // specific level beats a group — but the group still drops
        // org.springframework.http and core.codec to TRACE, and those are refused.
        assertThatThrownBy(() -> boot(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refusing to start")
                .hasMessageContaining("org.springframework.http");
    }

    @Test
    void prodWithQuietLogging_starts() {
        try (ConfigurableApplicationContext context = boot(prodEnvironment())) {
            assertThat(context.isActive()).isTrue();
        }
    }

    @Test
    void devIsNotEnforced_evenAtDebug() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles("dev");
        replaceSystemEnvironment(environment, Map.of("LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB", "DEBUG"));

        try (ConfigurableApplicationContext context = boot(environment)) {
            assertThat(context.isActive()).isTrue();
        }
    }

    // ------------------------------------------------------------------

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }

    private static ConfigurableApplicationContext boot(StandardEnvironment environment) {
        return new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .logStartupInfo(false)
                .run();
    }

    /** A prod environment with every required setting present, so only logging can fail it. */
    private static StandardEnvironment prodEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles("prod");
        Map<String, Object> secrets = new HashMap<>();
        secrets.put("carepath.security.jwt.secret", "guard-test-jwt-secret-0123456789abcdef");
        secrets.put("carepath.security.national-id-pepper", "guard-test-pepper-0123456789abcdefghij");
        secrets.put("spring.datasource.password", "guard-test-db");
        secrets.put("carepath.actuator.password", "guard-test-actuator");
        secrets.put("carepath.security.rate-limit.key-secret", "guard-test-rate-limit-key-0123456789abcdef");
        secrets.put("spring.data.redis.password", "guard-test-redis");
        secrets.put("server.tomcat.remoteip.internal-proxies", "172\\.30\\.0\\.10");
        environment.getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource("guardTestSecrets", secrets));
        return environment;
    }

    /** Swaps the real OS environment for {@code variables}, as Spring sees it. */
    private static void replaceSystemEnvironment(StandardEnvironment environment, Map<String, Object> variables) {
        MutablePropertySources sources = environment.getPropertySources();
        sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
    }
}
