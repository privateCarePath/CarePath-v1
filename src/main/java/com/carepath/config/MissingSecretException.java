package com.carepath.config;

import java.util.List;

/**
 * Thrown at startup when one or more required secrets are absent, too short, or
 * still set to a known development-only default, or when a setting the app is
 * unsafe without is missing or wrong. It is raised by
 * {@link RequiredSecretsEnvironmentPostProcessor} while the environment is being
 * prepared, before any bean exists, so the application fails fast: it never boots
 * with a missing or insecure secret and never falls back to a default.
 *
 * <p>The message names every offending setting (by its environment-variable name)
 * but <strong>never</strong> echoes any secret value.
 */
public class MissingSecretException extends IllegalStateException {

    public MissingSecretException(List<String> problems) {
        super("Refusing to start: required setting(s) misconfigured — "
                + String.join("; ", problems)
                + ". Set each via its environment variable (see deploy/server/README.md). "
                + "No secret has a working default in staging/production.");
    }
}
