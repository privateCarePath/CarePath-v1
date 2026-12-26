package com.carepath.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Refuses to start the application if a required secret is absent, too short, or
 * still a committed development default — in every environment except an
 * explicitly local one.
 *
 * <h2>Why an EnvironmentPostProcessor and not a bean</h2>
 * This runs immediately after the environment is prepared and <strong>before any
 * bean is created</strong>. That ordering is the whole point:
 *
 * <ul>
 *   <li><b>The error is the real one.</b> As an ordinary {@code InitializingBean},
 *       this check races the beans that consume the secrets. An empty
 *       {@code JWT_SECRET}, for instance, makes the {@code JwtService} bean blow up
 *       with a {@code WeakKeyException} about key length — technically correct and
 *       almost useless to the operator at 3am. Running first means the failure is
 *       always the clear one: <em>"JWT_SECRET is not set"</em>.</li>
 *   <li><b>Nothing is half-started.</b> No datasource is opened, no pool is filled,
 *       no scheduled job is registered before the process gives up.</li>
 * </ul>
 *
 * <h2>Fail closed: enforced unless only local profiles are explicitly active</h2>
 * The check used to run only under {@code staging} or {@code prod}, and the
 * default profile was {@code dev}. A container started without
 * {@code SPRING_PROFILES_ACTIVE} therefore booted on the committed development
 * secrets — including the JWT signing key, which anyone can read in this
 * repository and use to forge a platform-admin or staff token. Forgetting one
 * environment variable must not do that. The check now runs everywhere unless
 * the active profiles are <em>explicitly</em> {@code dev} and/or {@code test} and
 * nothing else; there is no default
 * profile, so a bare start has no development secrets to fall back on and
 * stops here with the list of what is missing.
 *
 * <p>Local workflows set the profile explicitly: {@code mvn spring-boot:run}
 * through the plugin configuration, and the test suite through
 * {@code src/test/resources/config/application.properties}.
 *
 * <p>Registered via {@code META-INF/spring.factories}. The rules themselves live in
 * {@link RequiredSecrets}, which is framework-free and unit-tested directly.
 */
public class RequiredSecretsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    /** The only profiles allowed to run on development-only secrets. */
    private static final Set<String> LOCAL_PROFILES = Set.of("dev", "test");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!isEnforced(environment)) {
            return;
        }

        List<RequiredSecrets.Secret> secrets = new ArrayList<>(List.of(
                // The JWT HMAC secret must be at least 32 bytes for HS256.
                new RequiredSecrets.Secret("JWT_SECRET (carepath.security.jwt.secret)",
                        environment.getProperty("carepath.security.jwt.secret"), 32),
                // The HMAC-SHA256 key for national-ID hashes (D9): at least 32 characters.
                // The only identity secret since D17: lose it and no new card can be
                // matched to a fingerprint already stored.
                new RequiredSecrets.Secret("NATIONAL_ID_PEPPER (carepath.security.national-id-pepper)",
                        environment.getProperty("carepath.security.national-id-pepper"), 32),
                new RequiredSecrets.Secret("DB_PASSWORD (spring.datasource.password)",
                        environment.getProperty("spring.datasource.password"), 1),
                new RequiredSecrets.Secret("MANAGEMENT_PASSWORD (carepath.actuator.password)",
                        environment.getProperty("carepath.actuator.password"), 1),
                // The lookup cache holds peppered hashes and patient ids rather than
                // numbers, so an unauthenticated Redis is not a plaintext disclosure —
                // but it is still a per-patient identifier and a facility-scoped
                // patient-id oracle, readable and writable by anyone who can reach the
                // port. The default was empty, and nothing failed without it, so an
                // environment could ship with an open cache and look healthy.
                new RequiredSecrets.Secret("REDIS_PASSWORD (spring.data.redis.password)",
                        environment.getProperty("spring.data.redis.password"), 1),
                // Keys the rate-limit buckets (HMAC), so a guessable value would let
                // an attacker predict or collide bucket keys.
                new RequiredSecrets.Secret("RATE_LIMIT_KEY_SECRET (carepath.security.rate-limit.key-secret)",
                        environment.getProperty("carepath.security.rate-limit.key-secret"), 32),
                // The seeded platform admin's password (A1). The dev default is
                // rejected like every other committed value.
                new RequiredSecrets.Secret("PLATFORM_ADMIN_PASSWORD (carepath.platform-admin.password)",
                        environment.getProperty("carepath.platform-admin.password"), 12),
                // Invite links are built from it (D14). Not secret, but required.
                new RequiredSecrets.Secret("APP_BASE_URL (carepath.app.base-url)",
                        environment.getProperty("carepath.app.base-url"), 1)));


        // Turnstile (AUTH-R24): its secret is required only when the challenge is on.
        if (Boolean.parseBoolean(environment.getProperty("carepath.security.turnstile.enabled", "false"))) {
            secrets.add(new RequiredSecrets.Secret("TURNSTILE_SECRET_KEY (carepath.security.turnstile.secret-key)",
                    environment.getProperty("carepath.security.turnstile.secret-key"), 1));
        }

        RequiredSecrets.validate(secrets);
        // An invite link over http would expose its token to anything on the path.
        String baseUrl = environment.getProperty("carepath.app.base-url");
        if (baseUrl != null && !baseUrl.isBlank() && !baseUrl.startsWith("https://")) {
            throw new MissingSecretException(List.of("APP_BASE_URL (carepath.app.base-url) must start with https://"));
        }
        validateNetwork(environment);
    }

    /** Settings the app runs without, but not safely (REL-7). */
    private static void validateNetwork(ConfigurableEnvironment environment) {
        List<String> problems = new ArrayList<>();
        // Unset, Tomcat believes X-Forwarded-For from every private address. Behind Docker that is everyone,
        // and whoever picks their own address picks their own rate limits.
        String proxies = environment.getProperty("server.tomcat.remoteip.internal-proxies");
        if (proxies == null || proxies.isBlank()) {
            problems.add("SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES (server.tomcat.remoteip.internal-proxies) "
                    + "is not set: give the reverse proxy's address, as a regular expression");
        }
        // Bound as the app binds it, so a list set by index is seen too.
        List<String> origins = Binder.get(environment)
                .bind("carepath.security.cors.allowed-origins", Bindable.listOf(String.class)).orElse(List.of());
        if (origins.stream().anyMatch(origin -> origin.contains("*"))) {
            problems.add("CORS_ALLOWED_ORIGINS (carepath.security.cors.allowed-origins) must list exact addresses, "
                    + "without *");
        }
        if (!problems.isEmpty()) {
            throw new MissingSecretException(problems);
        }
    }

    /**
     * Whether this environment must have real secrets: always, unless at least one
     * profile is active and <em>every</em> active profile is a local one. Nothing
     * is active by default, so an environment that names no profile is treated as
     * a real one; and a local profile cannot switch the check off for a real one
     * started alongside it ({@code prod,dev} is enforced), so a stray {@code dev}
     * in {@code SPRING_PROFILES_ACTIVE} never puts production on the dev secrets.
     */
    static boolean isEnforced(ConfigurableEnvironment environment) {
        String[] active = environment.getActiveProfiles();
        if (active.length == 0) {
            return true;
        }
        for (String profile : active) {
            if (!LOCAL_PROFILES.contains(profile)) {
                return true;
            }
        }
        return false;
    }
}
