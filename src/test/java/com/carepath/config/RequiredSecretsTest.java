package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link RequiredSecrets}, the validation core that makes the
 * application refuse to start when a required secret is missing.
 *
 * <p>The end-to-end version of this guarantee — a Spring context that actually fails
 * to refresh — is asserted in the application-context startup tests; this class pins
 * the rules themselves, including the two that matter most in practice: an empty
 * value is never treated as "configured", and a committed development default is
 * treated exactly like a missing secret.
 */
class RequiredSecretsTest {

    private static final String GOOD_SECRET = "a-genuinely-long-random-production-secret-value";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void refusesAnAbsentSecret(String value) {
        assertThatThrownBy(() -> RequiredSecrets.validate(List.of(secret(value))))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("JWT_SECRET")
                .hasMessageContaining("is not set");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "dev-only-insecure-secret-change-me-0123456789abcdef",
            "dev-only-national-id-pepper-change-me",
            "dev-only-national-id-encryption-key-change-me",
            "dev-only-id-document-encryption-key-change-me",
            "dev-only-id-document-signing-key-change-me",
            "dev-only-actuator-password-change-me",
            "dev-only-rate-limit-key-secret-change-me-0123456789"
    })
    void refusesAKnownDevelopmentDefault(String devDefault) {
        // These are committed and therefore public: using one in a real environment
        // is no better than having no secret at all, so it must fail the same way.
        assertThatThrownBy(() -> RequiredSecrets.validate(List.of(new RequiredSecrets.Secret(
                "JWT_SECRET", devDefault, 16))))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("development-only default");
    }

    @Test
    void refusesASecretShorterThanItsMinimum() {
        assertThatThrownBy(() -> RequiredSecrets.validate(List.of(
                new RequiredSecrets.Secret("JWT_SECRET", "too-short", 32))))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("too short")
                .hasMessageContaining("32");
    }

    @Test
    void reportsEveryOffendingSecretAtOnce() {
        // One restart should reveal the whole list, not the first problem only.
        assertThatThrownBy(() -> RequiredSecrets.validate(List.of(
                new RequiredSecrets.Secret("JWT_SECRET", "", 32),
                new RequiredSecrets.Secret("NATIONAL_ID_PEPPER", "", 16),
                new RequiredSecrets.Secret("DB_PASSWORD", GOOD_SECRET, 1))))
                .isInstanceOf(MissingSecretException.class)
                .hasMessageContaining("JWT_SECRET")
                .hasMessageContaining("NATIONAL_ID_PEPPER");
    }

    @Test
    void neverEchoesASecretValue() {
        // A startup failure is logged; the message must name the variable, not leak
        // whatever partial/wrong value was configured.
        String wrongButSecret = "s3cret-value-that-must-not-appear-anywhere";

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                RequiredSecrets.validate(List.of(new RequiredSecrets.Secret("JWT_SECRET", wrongButSecret, 999))));

        assertThat(thrown).isInstanceOf(MissingSecretException.class);
        assertThat(thrown.getMessage()).doesNotContain(wrongButSecret);
    }

    @Test
    void acceptsProperlyConfiguredSecrets() {
        assertThatCode(() -> RequiredSecrets.validate(List.of(
                new RequiredSecrets.Secret("JWT_SECRET", GOOD_SECRET, 32),
                new RequiredSecrets.Secret("NATIONAL_ID_PEPPER", GOOD_SECRET, 16))))
                .doesNotThrowAnyException();
    }

    private static RequiredSecrets.Secret secret(String value) {
        return new RequiredSecrets.Secret("JWT_SECRET", value, 32);
    }
}
