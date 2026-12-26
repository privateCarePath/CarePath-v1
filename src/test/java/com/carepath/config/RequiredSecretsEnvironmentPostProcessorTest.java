package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * When the required-secrets check runs. It fails closed: every environment is
 * treated as a real one unless {@code dev} or {@code test} is explicitly active.
 * The case that matters most is the first one — a container started without
 * {@code SPRING_PROFILES_ACTIVE} used to fall back to the dev profile and boot on
 * the committed JWT signing key.
 */
class RequiredSecretsEnvironmentPostProcessorTest {

    private static final String PROXY = "172\\.30\\.0\\.10";

    private final RequiredSecretsEnvironmentPostProcessor processor = new RequiredSecretsEnvironmentPostProcessor();

    @Test
    void withNoProfileAtAll_secretsAreEnforced() {
        assertThat(RequiredSecretsEnvironmentPostProcessor.isEnforced(new MockEnvironment())).isTrue();
    }

    @Test
    void underProdOrStagingOrAnyUnlistedProfile_secretsAreEnforced() {
        for (String profile : new String[] {"prod", "staging", "local", "demo"}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profile);
            assertThat(RequiredSecretsEnvironmentPostProcessor.isEnforced(environment))
                    .as(profile).isTrue();
        }
    }

    @Test
    void aLocalProfileAlongsideARealOne_doesNotSwitchTheCheckOff() {
        // e.g. SPRING_PROFILES_ACTIVE=prod,dev by mistake, or a test that boots
        // "prod" on top of the suite's default "dev".
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod", "dev");
        assertThat(RequiredSecretsEnvironmentPostProcessor.isEnforced(environment)).isTrue();
    }

    @Test
    void devAndTestTogether_areStillLocal() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev", "test");
        assertThat(RequiredSecretsEnvironmentPostProcessor.isEnforced(environment)).isFalse();
    }

    @Test
    void underAnExplicitDevOrTestProfile_secretsAreNotEnforced() {
        for (String profile : new String[] {"dev", "test"}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profile);
            assertThat(RequiredSecretsEnvironmentPostProcessor.isEnforced(environment))
                    .as(profile).isFalse();
        }
    }

    @Test
    void aProfilelessStartWithTheCommittedDevSecrets_refusesToBoot() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("carepath.security.jwt.secret", "dev-only-insecure-secret-change-me-0123456789abcdef")
                .withProperty("carepath.security.national-id-pepper", "dev-only-national-id-pepper-change-me");

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void aDevStart_isLeftAlone() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");

        processor.postProcessEnvironment(environment, new SpringApplication());
    }

    @Test
    void rateLimitKeySecretIsRequired() {
        MockEnvironment missing = new MockEnvironment();
        assertThatThrownBy(() -> processor.postProcessEnvironment(missing, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("RATE_LIMIT_KEY_SECRET");

        MockEnvironment tooShort = new MockEnvironment()
                .withProperty("carepath.security.rate-limit.key-secret", "short");
        assertThatThrownBy(() -> processor.postProcessEnvironment(tooShort, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("RATE_LIMIT_KEY_SECRET")
                .hasMessageContaining("too short")
                .hasMessageContaining("32");

        MockEnvironment devDefault = new MockEnvironment()
                .withProperty("carepath.security.rate-limit.key-secret",
                        "dev-only-rate-limit-key-secret-change-me-0123456789");
        assertThatThrownBy(() -> processor.postProcessEnvironment(devDefault, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("RATE_LIMIT_KEY_SECRET")
                .hasMessageContaining("development-only default");
    }

    /** D9: the pepper keys an HMAC, so it needs at least 32 characters (A0 required 16). */
    @Test
    void nationalIdPepperNeeds32() {
        MockEnvironment tooShort = new MockEnvironment()
                .withProperty("carepath.security.national-id-pepper", "a".repeat(31));
        assertThatThrownBy(() -> processor.postProcessEnvironment(tooShort, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("NATIONAL_ID_PEPPER (carepath.security.national-id-pepper) is too short")
                .hasMessageContaining("32");

        MockEnvironment longEnough = new MockEnvironment()
                .withProperty("carepath.security.national-id-pepper", "a".repeat(32));
        assertThatThrownBy(() -> processor.postProcessEnvironment(longEnough, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("NATIONAL_ID_PEPPER"));
    }

    @Test
    void allA1SecretsAreReportedAtOnce() {
        MockEnvironment environment = new MockEnvironment();
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .satisfies(ex -> assertThat(ex.getMessage())
                        .contains("JWT_SECRET", "NATIONAL_ID_PEPPER",
                                "DB_PASSWORD", "MANAGEMENT_PASSWORD", "REDIS_PASSWORD", "RATE_LIMIT_KEY_SECRET",
                                "PLATFORM_ADMIN_PASSWORD", "APP_BASE_URL")
                        // D17: national IDs are kept only as the HMAC fingerprint.
                        .doesNotContain("ID_DOC_", "NATIONAL_ID_ENCRYPTION_KEY"));
    }

    @Test
    void theTestProfileValuesPassValidationEvenWhenEnforced() throws Exception {
        // application-test.yml must satisfy the A0 list, so a test context booted
        // with an enforced (non-local) profile alongside it would still start.
        MockEnvironment environment = new MockEnvironment();
        for (org.springframework.core.env.PropertySource<?> source : new YamlPropertySourceLoader()
                .load("test", new ClassPathResource("application-test.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        // Not in application-test.yml: the forwarded-header tests need Tomcat's own default.
        environment.setProperty("server.tomcat.remoteip.internal-proxies", PROXY);
        environment.setActiveProfiles("prod");

        assertThatCode(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .doesNotThrowAnyException();
    }

    /**
     * Every secret with a minimum length, checked at the boundary (A0 carry:
     * parameterised rather than one hand-written test per secret).
     */
    @ParameterizedTest(name = "{0} needs {2}")
    @CsvSource({
            "JWT_SECRET, carepath.security.jwt.secret, 32",
            "NATIONAL_ID_PEPPER, carepath.security.national-id-pepper, 32",
            "RATE_LIMIT_KEY_SECRET, carepath.security.rate-limit.key-secret, 32",
            "PLATFORM_ADMIN_PASSWORD, carepath.platform-admin.password, 12",
    })
    void eachSecretEnforcesItsMinimumLength(String name, String property, int min) {
        MockEnvironment tooShort = new MockEnvironment().withProperty(property, "x".repeat(min - 1));
        assertThatThrownBy(() -> processor.postProcessEnvironment(tooShort, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining(name + " (" + property + ") is too short (needs at least " + min + " characters)");

        MockEnvironment exact = new MockEnvironment().withProperty(property, "x".repeat(min));
        assertThatThrownBy(() -> processor.postProcessEnvironment(exact, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(name + " ("));
    }

    /** D14: invite links must not travel over http outside dev/test. */
    @Test
    void appBaseUrlMustBeHttps() throws Exception {
        java.util.Map<String, Object> env = new HashMap<>(ENV_VARS);
        env.put("APP_BASE_URL", "http://app.example.test");
        StandardEnvironment environment = baseYmlWith(env);
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("APP_BASE_URL (carepath.app.base-url) must start with https://");
    }

    @Test
    void thePlatformAdminDevDefaultIsRejected() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("carepath.platform-admin.password", "dev-only-platform-admin-password-change-me");
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("PLATFORM_ADMIN_PASSWORD (carepath.platform-admin.password) is still set to a known development-only default");
    }

    private static final Map<String, Object> ENV_VARS = Map.of(
            "JWT_SECRET", "env-jwt-secret-0123456789-abcdefghijklmnop",
            "NATIONAL_ID_PEPPER", "env-national-id-pepper-0123456789abcdef",
            "DB_PASSWORD", "env-db-password",
            "MANAGEMENT_PASSWORD", "env-management-password",
            "REDIS_PASSWORD", "env-redis-password",
            "RATE_LIMIT_KEY_SECRET", "env-rate-limit-key-secret-0123456789-abcdef",
            "PLATFORM_ADMIN_PASSWORD", "env-platform-admin-password",
            "APP_BASE_URL", "https://app.example.test",
            "SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES", PROXY);

    /** application.yml resolved against the given env vars, as a real environment would see it. */
    private static StandardEnvironment baseYmlWith(Map<String, Object> envVars) throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, envVars));
        for (org.springframework.core.env.PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        environment.setActiveProfiles("prod");
        return environment;
    }

    @Test
    void baseYmlBindsEveryA1SecretFromItsEnvVar() throws Exception {
        assertThatCode(() -> processor.postProcessEnvironment(baseYmlWith(ENV_VARS), new SpringApplication()))
                .doesNotThrowAnyException();

        for (String name : ENV_VARS.keySet()) {
            Map<String, Object> withoutOne = new HashMap<>(ENV_VARS);
            withoutOne.remove(name);
            StandardEnvironment environment = baseYmlWith(withoutOne);
            assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                    .as(name)
                    .isInstanceOf(MissingSecretException.class)
                    .hasMessageContaining(name + " (");
        }
    }

    /** AUTH-R24: the Turnstile secret is required exactly when the challenge is on; test secrets are rejected. */
    @Test
    void turnstileSecret_isRequiredOnlyWhenEnabled() throws Exception {
        assertThatCode(() -> processor.postProcessEnvironment(baseYmlWith(ENV_VARS), new SpringApplication()))
                .doesNotThrowAnyException();

        Map<String, Object> on = new HashMap<>(ENV_VARS);
        on.put("TURNSTILE_ENABLED", "true");
        StandardEnvironment missing = baseYmlWith(on);
        assertThatThrownBy(() -> processor.postProcessEnvironment(missing, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("TURNSTILE_SECRET_KEY");

        on.put("TURNSTILE_SECRET_KEY", "1x0000000000000000000000000000000AA");
        StandardEnvironment testSecret = baseYmlWith(on);
        assertThatThrownBy(() -> processor.postProcessEnvironment(testSecret, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("development-only default");

        on.put("TURNSTILE_SECRET_KEY", "0x4AAAAAAA-a-real-looking-secret");
        StandardEnvironment real = baseYmlWith(on);
        assertThatCode(() -> processor.postProcessEnvironment(real, new SpringApplication())).doesNotThrowAnyException();
    }

    @Test
    void turnstileIsNotInTheA0List() {
        MockEnvironment environment = new MockEnvironment();

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .satisfies(ex -> assertThat(ex.getMessage())
                        .doesNotContain("TURNSTILE"));
    }

    /** Without it the server believes X-Forwarded-For from every private address, so the rate limits can be dodged. */
    @Test
    void withoutTheProxyAddress_refusesToStart() throws Exception {
        for (String proxy : new String[] {null, "", "  "}) {
            Map<String, Object> env = new HashMap<>(ENV_VARS);
            if (proxy == null) {
                env.remove("SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES");
            } else {
                env.put("SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES", proxy);
            }
            StandardEnvironment environment = baseYmlWith(env);
            assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                    .as("proxy '%s'", proxy)
                    .isInstanceOf(MissingSecretException.class)
                    .hasMessageContaining("SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES")
                    .hasMessageContaining("deploy/server/README.md");

            environment.setActiveProfiles("dev");
            assertThatCode(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                    .doesNotThrowAnyException();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "https://*.example.com", "https://app.example.test, https://*.example.com"})
    void aWildcardOrigin_refusesToStart(String origins) throws Exception {
        Map<String, Object> env = new HashMap<>(ENV_VARS);
        env.put("CORS_ALLOWED_ORIGINS", origins);
        StandardEnvironment environment = baseYmlWith(env);
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("CORS_ALLOWED_ORIGINS");
    }

    /** The other way Spring reads a list from the environment. */
    @Test
    void aWildcardOriginSetByItsIndex_refusesToStart() throws Exception {
        Map<String, Object> env = new HashMap<>(ENV_VARS);
        env.put("CAREPATH_SECURITY_CORS_ALLOWED_ORIGINS_0", "https://app.example.test");
        env.put("CAREPATH_SECURITY_CORS_ALLOWED_ORIGINS_1", "*");
        StandardEnvironment environment = baseYmlWith(env);
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("CORS_ALLOWED_ORIGINS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "http://localhost:8080", "https://a.example.test,https://b.example.test"})
    void noOriginOrExactOnes_start(String origins) throws Exception {
        Map<String, Object> env = new HashMap<>(ENV_VARS);
        env.put("CORS_ALLOWED_ORIGINS", origins);
        assertThatCode(() -> processor.postProcessEnvironment(baseYmlWith(env), new SpringApplication()))
                .doesNotThrowAnyException();
    }
}
