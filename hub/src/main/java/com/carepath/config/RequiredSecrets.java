package com.carepath.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The pure validation core behind {@link RequiredSecretsEnvironmentPostProcessor}: given the set
 * of required secrets, it reports every one that is absent, too short, or still a
 * known committed development default, and throws a single aggregated
 * {@link MissingSecretException} if any fails.
 *
 * <p>Kept framework-free so the "the app refuses to start when a required secret
 * is absent" guarantee can be unit-tested directly, without a Spring context.
 */
public final class RequiredSecrets {

    /**
     * The development-only values committed in {@code application-dev.yml}. Using
     * any of these in staging/production is treated exactly like a missing secret —
     * they are public, so they grant no security.
     */
    static final Set<String> KNOWN_DEV_DEFAULTS = Set.of(
            "dev-only-insecure-secret-change-me-0123456789abcdef",
            "dev-only-national-id-pepper-change-me",
            // No longer read (D17), kept so an old .env copied forward is still refused.
            "dev-only-national-id-encryption-key-change-me",
            "dev-only-id-document-encryption-key-change-me",
            "dev-only-id-document-signing-key-change-me",
            "dev-only-actuator-password-change-me",
            "dev-only-platform-admin-password-change-me",
            "dev-only-rate-limit-key-secret-change-me-0123456789",
            // Cloudflare's published Turnstile test secrets
            // (https://developers.cloudflare.com/turnstile/troubleshooting/testing/).
            // The first passes every request; all three are public.
            "1x0000000000000000000000000000000AA",
            "2x0000000000000000000000000000000AA",
            "3x0000000000000000000000000000000AA");

    private RequiredSecrets() {
    }

    /**
     * Validates every supplied secret and throws if any is missing/weak.
     *
     * @throws MissingSecretException listing every offending secret by name (never
     *                                its value)
     */
    public static void validate(List<Secret> secrets) {
        List<String> problems = new ArrayList<>();
        for (Secret secret : secrets) {
            String value = secret.value();
            if (value == null || value.isBlank()) {
                problems.add(secret.name() + " is not set");
            } else if (KNOWN_DEV_DEFAULTS.contains(value.trim())) {
                problems.add(secret.name() + " is still set to a known development-only default");
            } else if (value.length() < secret.minLength()) {
                problems.add(secret.name() + " is too short (needs at least " + secret.minLength() + " characters)");
            }
        }
        if (!problems.isEmpty()) {
            throw new MissingSecretException(problems);
        }
    }

    /**
     * A required secret: its human-facing {@code name} (the environment variable),
     * its resolved {@code value}, and the minimum acceptable length.
     */
    public record Secret(String name, String value, int minLength) {
    }
}
