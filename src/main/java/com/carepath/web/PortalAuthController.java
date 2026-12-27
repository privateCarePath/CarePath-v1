package com.carepath.web;

import java.util.Map;

import com.carepath.portal.IssuedPatientSession;
import com.carepath.portal.PatientAuthService;
import com.carepath.portal.PatientSessionService;
import com.carepath.security.PatientRefreshCookie;
import com.carepath.service.InvalidRefreshTokenException;
import com.carepath.web.dto.ErrorResponse;
import com.carepath.web.dto.PortalAuthResponse;
import com.carepath.web.dto.PortalLinkRequest;
import com.carepath.web.dto.PortalLoginRequest;
import com.carepath.web.dto.PortalSetupRequest;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The portal chain's public routes (A7). Each is a named permitAll in {@code SecurityConfig}
 * and a line in {@code AuthorizationCoverageTest.PUBLIC_ENDPOINTS}.
 */
@RestController
@RequestMapping("/api/v1/portal/auth")
public class PortalAuthController {

    private static final Map<String, String> LOGGED_OUT = Map.of("status", "ok");

    private final PatientAuthService auth;
    private final PatientSessionService sessions;
    private final PatientRefreshCookie cookie;
    private final GlobalExceptionHandler errors;

    public PortalAuthController(PatientAuthService auth, PatientSessionService sessions, PatientRefreshCookie cookie,
                                GlobalExceptionHandler errors) {
        this.auth = auth;
        this.sessions = sessions;
        this.cookie = cookie;
        this.errors = errors;
    }

    /** First use, and every later one: a new link from a doctor is how a patient replaces a forgotten password. */
    @PostMapping("/setup")
    public ResponseEntity<PortalAuthResponse> setup(@Valid @RequestBody PortalSetupRequest request) {
        return withCookie(auth.setup(request.token(), request.email(), request.password()));
    }

    /** Signs in to the account the patient already has, from a doctor's link, and adds that doctor's clinic. */
    @PostMapping("/link")
    public ResponseEntity<PortalAuthResponse> link(@Valid @RequestBody PortalLinkRequest request) {
        return withCookie(auth.addClinic(request.token(), request.email(), request.password()));
    }

    @PostMapping("/login")
    public ResponseEntity<PortalAuthResponse> login(@Valid @RequestBody PortalLoginRequest request) {
        return withCookie(auth.login(request.email(), request.password()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<PortalAuthResponse> refresh(
            @CookieValue(name = PatientRefreshCookie.NAME, required = false) Cookie sent) {
        return withCookie(sessions.refresh(Cookies.value(sent)));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @CookieValue(name = PatientRefreshCookie.NAME, required = false) Cookie sent) {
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

    private ResponseEntity<PortalAuthResponse> withCookie(IssuedPatientSession session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.issue(session.refreshToken(), session.refreshExpiresAt()).toString())
                .body(session.body());
    }
}
