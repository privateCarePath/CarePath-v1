package com.carepath.security;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The platform operator's refresh cookie (disadvantage #6): {@code HttpOnly},
 * {@code Secure}, {@code SameSite=Strict}, scoped to {@code /api/v1/platform/auth},
 * never in a body. Its own name and path, so the staff cookie never reaches the
 * platform routes and the other way round. {@code SameSite=Strict} is load-bearing:
 * the platform chain has CSRF off (see the note in {@link SecurityConfig}).
 */
@Component
public class PlatformRefreshCookie {

    public static final String NAME = "carepath_platform_refresh";
    public static final String PATH = "/api/v1/platform/auth";

    /** Max-Age runs to the token's own expiry, so the browser drops it when the server would refuse it. */
    public ResponseCookie issue(String rawToken, OffsetDateTime expiresAt) {
        Duration left = Duration.between(OffsetDateTime.now(), expiresAt);
        return base(rawToken).maxAge(left.isNegative() ? Duration.ZERO : left).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(true).sameSite("Strict").path(PATH);
    }
}
