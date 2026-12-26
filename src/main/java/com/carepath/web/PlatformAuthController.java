package com.carepath.web;

import java.util.Map;

import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;

import com.carepath.security.PlatformRefreshCookie;
import com.carepath.service.InvalidRefreshTokenException;
import com.carepath.service.IssuedPlatformSession;
import com.carepath.service.PlatformAuthService;
import com.carepath.service.PlatformSessionService;
import com.carepath.web.dto.ErrorResponse;
import com.carepath.web.dto.PlatformAdminAuthResponse;
import com.carepath.web.dto.PlatformAdminLoginRequest;
import com.carepath.web.dto.PlatformSessionResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform chain's public routes: sign-in, and since disadvantage #6 refresh and
 * sign-out, which read the operator's refresh cookie. Each is a named permitAll in
 * {@code SecurityConfig} and a line in {@code AuthorizationCoverageTest.PUBLIC_ENDPOINTS}.
 */
@RestController
@RequestMapping("/api/v1/platform/auth")
public class PlatformAuthController {

    private static final Map<String, String> LOGGED_OUT = Map.of("status", "ok");

    private final PlatformAuthService platformAuthService;
    private final PlatformSessionService sessions;
    private final PlatformRefreshCookie cookie;
    private final GlobalExceptionHandler errors;

    public PlatformAuthController(PlatformAuthService platformAuthService, PlatformSessionService sessions,
                                  PlatformRefreshCookie cookie, GlobalExceptionHandler errors) {
        this.platformAuthService = platformAuthService;
        this.sessions = sessions;
        this.cookie = cookie;
        this.errors = errors;
    }

    @PostMapping("/login")
    public ResponseEntity<PlatformAdminAuthResponse> login(@Valid @RequestBody PlatformAdminLoginRequest request) {
        return withCookie(platformAuthService.login(request.email(), request.password()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<PlatformSessionResponse> refresh(
            @CookieValue(name = PlatformRefreshCookie.NAME, required = false) Cookie sent) {
        return withCookie(sessions.refresh(Cookies.value(sent)));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @CookieValue(name = PlatformRefreshCookie.NAME, required = false) Cookie sent) {
        sessions.revoke(Cookies.value(sent));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.clear().toString()).body(LOGGED_OUT);
    }

    /** A refused refresh is the uniform 401 and also drops the cookie, so the browser stops sending it. */
    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<ErrorResponse> refused(InvalidRefreshTokenException ex) {
        ResponseEntity<ErrorResponse> response = errors.handleDomain(ex);
        return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders())
                .header(HttpHeaders.SET_COOKIE, cookie.clear().toString())
                .body(response.getBody());
    }

    private <T> ResponseEntity<T> withCookie(IssuedPlatformSession<T> session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.issue(session.refreshToken(), session.refreshExpiresAt()).toString())
                .body(session.body());
    }
}
