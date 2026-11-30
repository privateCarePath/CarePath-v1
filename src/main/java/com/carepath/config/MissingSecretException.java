package com.carepath.config;

import java.util.List;

/**
 * Thrown at startup when one or more required secrets are absent, too short, or
 * still set to a known development-only default. It is raised by
 * {@link RequiredSecretsEnvironmentPostProcessor} while the environment is being
 * prepared, before any bean exists, so the application fails fast: it never boots
 * with a missing or insecure secret and never falls back to a default.
 *
 * <p>The message names every offending secret (by its environment-variable name)
 * but <strong>never</strong> echoes any secret value.
 */
public class MissingSecretException extends IllegalStateException {

    public MissingSecretException(List<String> problems) {
        super("Refusing to start: required secret(s) misconfigured — "
                + String.join("; ", problems)
                + ". Set each via its environment variable (see DEPLOYMENT.md). "
                + "No secret has a working default in staging/production.");
    }
}
