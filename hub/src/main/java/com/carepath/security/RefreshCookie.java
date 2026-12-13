package com.carepath.security;

import java.time.Duration;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The staff refresh cookie (AUTH-R22), ported from legacy: {@code HttpOnly},
 * {@code Secure}, {@code SameSite=Strict}, scoped to {@code /api/v1/auth}, never in
 * a body. {@code SameSite=Strict} is load-bearing: the staff chain has CSRF off, and
 * this attribute is what keeps a forged cross-site refresh or logout from carrying
 * the cookie (see the note in {@link SecurityConfig}).
 */
@Component
public class RefreshCookie {

    public static final String NAME = "carepath_refresh";
    public static final String STAFF_PATH = "/api/v1/auth";

    private final CarePathSecurityProperties properties;

    public RefreshCookie(CarePathSecurityProperties properties) {
        this.properties = properties;
    }

    public ResponseCookie issue(String rawToken) {
        return base(rawToken).maxAge(properties.getJwt().getRefreshTtl()).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(true).sameSite("Strict").path(STAFF_PATH);
    }
}
