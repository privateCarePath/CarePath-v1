package com.carepath.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.carepath.config.RateLimitConfig;
import com.carepath.security.RedisRateLimiter.FailMode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Which public routes are rate limited, and with which buckets (AUTH-R1…R4). Six
 * more buckets live in services rather than here, because their keys are known only
 * after authentication; they are listed in the table for completeness.
 *
 * <table>
 *   <caption>A2 bucket table</caption>
 *   <tr><th>Route</th><th>Buckets</th><th>Fail mode</th></tr>
 *   <tr><td>{@code POST /api/v1/auth/login}</td><td>IP 60/min; account 5/min</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/platform/auth/login}</td><td>same budget, separate buckets</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/auth/accept-invite}</td><td>IP 10/10min</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/auth/forgot-password} (A9)</td><td>IP 10/10min; account 3/hour</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/auth/reset-password} (A9)</td><td>IP 10/10min</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/auth/refresh}</td><td>IP 60/min</td><td>open</td></tr>
 *   <tr><td>{@code POST /api/v1/platform/auth/refresh} and {@code /logout} (#6)</td><td>IP 60/min each</td><td>open</td></tr>
 *   <tr><td>{@code POST /api/v1/portal/auth/login} (A7)</td><td>same budget as the other sign-ins, separate
 *       buckets</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/portal/auth/setup} (A7)</td><td>IP 10/10min</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/portal/auth/link} (A7)</td><td>IP 60/min; account 5/min</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/portal/auth/refresh} and {@code /logout} (A7)</td><td>IP 60/min each</td><td>open</td></tr>
 *   <tr><td>{@code POST /api/v1/facilities/search}</td><td>IP 30/min</td><td>open</td></tr>
 *   <tr><td>National-ID card check ({@code IdentityVerificationService}, D17)</td>
 *       <td>staff role 30/hour ({@code identity-check-staff})</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/patients/lookup} ({@code PatientService}, A4)</td>
 *       <td>staff member 10/min ({@code patient-lookup-staff})</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/auth/change-password} ({@code MyAccountService}, A9)</td>
 *       <td>login 5/10min ({@code staff-password-change})</td><td>closed</td></tr>
 *   <tr><td>{@code POST /api/v1/me/email-code} ({@code EmailConfirmationService}, A9)</td>
 *       <td>login 3/hour ({@code staff-email-code})</td><td>closed</td></tr>
 *   <tr><td>{@code PUT /api/v1/me/licence} ({@code MyLicenceService}, A10)</td>
 *       <td>login 5/hour ({@code staff-licence})</td><td>closed</td></tr>
 *   <tr><td>{@code GET /api/v1/portal/visits} and {@code /{id}} ({@code PortalVisitService}, A7),
 *       {@code POST /{id}/confirm} and {@code /{id}/dispute} ({@code PortalReviewService}, A6), and
 *       {@code GET /api/v1/portal/access-log} ({@code PortalAccessLogService}, A9)</td>
 *       <td>portal account 30/min together ({@code portal-visits-account})</td><td>open</td></tr>
 *   <tr><td>{@code GET /api/v1/portal/history.pdf} ({@code PortalHistoryService}, A8)</td>
 *       <td>portal account 5/10min ({@code portal-pdf-account})</td><td>open</td></tr>
 * </table>
 *
 * <p>Address buckets are spent by {@link RateLimitFilter}, before the robot check; account buckets by
 * {@link AccountRateLimitFilter}, after it, so a stranger who fails the check spends nobody's allowance.
 *
 * <p>Keys come from {@link RateLimitKeys}: the client address (Cloudflare-aware),
 * and for logins an HMAC of the account, so no bucket name ever holds an email.
 * No bucket key is ever derived from a national ID (AUTH-R4).
 */
@Component
public class RateLimitPolicy {

    /** Builds a limiter; {@link RateLimitConfig#limiter} in production. */
    @FunctionalInterface
    public interface LimiterFactory {
        RateLimiter limiter(String bucketName, int capacity, Duration window, FailMode failMode);
    }

    /** How a bucket is keyed. */
    enum KeyKind { IP, STAFF_ACCOUNT, PLATFORM_ACCOUNT, PATIENT_ACCOUNT }

    record Limit(String name, RateLimiter limiter, Duration window, KeyKind keyKind) {
    }

    record Route(String path, List<Limit> limits) {
        boolean needsBody() {
            return limits.stream().anyMatch(l -> l.keyKind() != KeyKind.IP);
        }
    }

    private final Map<String, Route> routes;
    private final RateLimitKeys keys;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    @Autowired
    public RateLimitPolicy(RateLimitConfig config, RateLimitKeys keys, CarePathSecurityProperties properties,
                           ObjectMapper objectMapper) {
        this(config::limiter, keys, properties.getRateLimit(), objectMapper);
    }

    public RateLimitPolicy(LimiterFactory factory, RateLimitKeys keys, CarePathSecurityProperties.RateLimit config,
                           ObjectMapper objectMapper) {
        this.keys = keys;
        this.objectMapper = objectMapper;
        this.enabled = config.isEnabled();
        this.routes = Stream.of(
                route("/api/v1/auth/login",
                        limit(factory, "staff-login-ip", config.getLoginIp(), FailMode.CLOSED, KeyKind.IP),
                        limit(factory, "staff-login-account", config.getLoginAccount(), FailMode.CLOSED,
                                KeyKind.STAFF_ACCOUNT)),
                route("/api/v1/platform/auth/login",
                        limit(factory, "platform-login-ip", config.getLoginIp(), FailMode.CLOSED, KeyKind.IP),
                        limit(factory, "platform-login-account", config.getLoginAccount(), FailMode.CLOSED,
                                KeyKind.PLATFORM_ACCOUNT)),
                route("/api/v1/portal/auth/login",
                        limit(factory, "portal-login-ip", config.getLoginIp(), FailMode.CLOSED, KeyKind.IP),
                        limit(factory, "portal-login-account", config.getLoginAccount(), FailMode.CLOSED,
                                KeyKind.PATIENT_ACCOUNT)),
                route("/api/v1/auth/accept-invite",
                        limit(factory, "accept-invite-ip", config.getAcceptInviteIp(), FailMode.CLOSED, KeyKind.IP)),
                route("/api/v1/auth/forgot-password",
                        limit(factory, "forgot-password-ip", config.getForgotPasswordIp(), FailMode.CLOSED, KeyKind.IP),
                        limit(factory, "forgot-password-account", config.getForgotPasswordAccount(), FailMode.CLOSED,
                                KeyKind.STAFF_ACCOUNT)),
                route("/api/v1/auth/reset-password",
                        limit(factory, "reset-password-ip", config.getResetPasswordIp(), FailMode.CLOSED, KeyKind.IP)),
                route("/api/v1/portal/auth/setup",
                        limit(factory, "portal-setup-ip", config.getAcceptInviteIp(), FailMode.CLOSED, KeyKind.IP)),
                route("/api/v1/portal/auth/link",
                        limit(factory, "portal-link-ip", config.getLoginIp(), FailMode.CLOSED, KeyKind.IP),
                        limit(factory, "portal-link-account", config.getLoginAccount(), FailMode.CLOSED,
                                KeyKind.PATIENT_ACCOUNT)),
                route("/api/v1/auth/refresh",
                        limit(factory, "refresh-ip", config.getRefreshIp(), FailMode.OPEN, KeyKind.IP)),
                route("/api/v1/platform/auth/refresh",
                        limit(factory, "platform-refresh-ip", config.getRefreshIp(), FailMode.OPEN, KeyKind.IP)),
                route("/api/v1/platform/auth/logout",
                        limit(factory, "platform-logout-ip", config.getRefreshIp(), FailMode.OPEN, KeyKind.IP)),
                route("/api/v1/portal/auth/refresh",
                        limit(factory, "portal-refresh-ip", config.getRefreshIp(), FailMode.OPEN, KeyKind.IP)),
                route("/api/v1/portal/auth/logout",
                        limit(factory, "portal-logout-ip", config.getRefreshIp(), FailMode.OPEN, KeyKind.IP)),
                route("/api/v1/facilities/search",
                        limit(factory, "facility-search-ip", config.getFacilitySearchIp(), FailMode.OPEN, KeyKind.IP)))
                .collect(Collectors.toUnmodifiableMap(Route::path, Function.identity()));
    }

    private static Route route(String path, Limit... limits) {
        return new Route(path, List.of(limits));
    }

    private static Limit limit(LimiterFactory factory, String name, CarePathSecurityProperties.RateLimit.Bucket bucket,
                               FailMode failMode, KeyKind keyKind) {
        return new Limit(name, factory.limiter(name, bucket.getCapacity(), bucket.getWindow(), failMode),
                bucket.getWindow(), keyKind);
    }

    /** The route this request is limited under, or {@code null} when none applies. */
    Route routeFor(HttpServletRequest request) {
        if (!enabled || !"POST".equals(request.getMethod())) {
            return null;
        }
        return routes.get(RoutedPath.of(request));
    }

    /**
     * Spends one token of the caller's address and returns the bucket that refused, or {@code null}.
     *
     * @throws RateLimitUnavailableException when a fail-closed store is unreachable
     */
    Limit consumeAddress(Route route, HttpServletRequest request) {
        return consume(route, request, null, false);
    }

    /**
     * Spends one token of the account the body names, and returns the bucket that refused, or {@code null}.
     * A body without a field the key needs spends nothing: the controller refuses it.
     *
     * @throws RateLimitUnavailableException when a fail-closed store is unreachable
     */
    Limit consumeAccount(Route route, HttpServletRequest request, JsonNode body) {
        return consume(route, request, body, true);
    }

    private Limit consume(Route route, HttpServletRequest request, JsonNode body, boolean account) {
        for (Limit limit : route.limits()) {
            if ((limit.keyKind() != KeyKind.IP) != account) {
                continue;
            }
            String key = key(limit.keyKind(), request, body);
            if (key != null && !limit.limiter().tryConsume(key)) {
                return limit;
            }
        }
        return null;
    }

    private String key(KeyKind kind, HttpServletRequest request, JsonNode json) {
        return switch (kind) {
            case IP -> "ip:" + keys.ip(request);
            case STAFF_ACCOUNT -> {
                String email = text(json, "email");
                Long facility = number(json, "facility_id");
                yield email == null || facility == null ? null
                        : keys.account(RateLimitKeys.Realm.STAFF, facility + ":" + email);
            }
            case PLATFORM_ACCOUNT -> {
                String email = text(json, "email");
                yield email == null ? null : keys.account(RateLimitKeys.Realm.PLATFORM, email);
            }
            case PATIENT_ACCOUNT -> {
                String email = text(json, "email");
                yield email == null ? null : keys.account(RateLimitKeys.Realm.PATIENT, email);
            }
        };
    }

    private static String text(JsonNode json, String field) {
        if (json == null || !json.hasNonNull(field) || !json.get(field).isString()) {
            return null;
        }
        String value = json.get(field).asString().trim().toLowerCase(Locale.ROOT);
        return value.isEmpty() ? null : value;
    }

    /** As the controller reads it: a number, or one in quotes. Neither may be a way around the bucket. */
    private static Long number(JsonNode json, String field) {
        JsonNode value = json == null ? null : json.get(field);
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            // 7.5 counts as 7, as in the controller; a number too large for an id is none.
            OptionalLong whole = value.isNumber() ? value.asLongOpt() : OptionalLong.empty();
            return whole.isPresent() ? whole.getAsLong() : null;
        }
        try {
            return Long.valueOf(value.asString().trim());
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** The body as an object, or {@code null} when it is not one, or gives a field twice. */
    JsonNode parse(byte[] body) {
        try {
            JsonNode node = objectMapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readTree(body);
            return node != null && node.isObject() ? node : null;
        } catch (JacksonException malformed) {
            return null;
        }
    }

    /** For tests and diagnostics: the configured route paths. */
    List<String> paths() {
        return new ArrayList<>(routes.keySet());
    }
}
