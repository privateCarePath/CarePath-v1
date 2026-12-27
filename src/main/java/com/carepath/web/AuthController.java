package com.carepath.web;

import java.util.Map;

import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;

import com.carepath.security.RefreshCookie;
import com.carepath.service.AuthService;
import com.carepath.service.MyAccountService;
import com.carepath.service.IssuedSession;
import com.carepath.service.PasswordResetService;
import com.carepath.service.RefreshTokenService;
import com.carepath.web.dto.ChangePasswordRequest;
import com.carepath.web.dto.AcceptInviteRequest;
import com.carepath.web.dto.AuthOptionsResponse;
import com.carepath.web.dto.AuthResponse;
import com.carepath.web.dto.ForgotPasswordRequest;
import com.carepath.web.dto.LoginRequest;
import com.carepath.web.dto.ResetPasswordRequest;
import com.carepath.web.dto.TokenPairResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Staff auth routes. All but the change of one's own password are public, each a named
 * permitAll in {@code SecurityConfig} and a line in
 * {@code AuthorizationCoverageTest.PUBLIC_ENDPOINTS}. The refresh token travels only in
 * the cookie (AUTH-R22).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Map<String, String> LOGGED_OUT = Map.of("status", "ok");

    private final AuthService authService;
    private final MyAccountService myAccount;
    private final PasswordResetService passwordReset;
    private final RefreshTokenService refreshTokens;
    private final RefreshCookie refreshCookie;

    public AuthController(AuthService authService, MyAccountService myAccount, PasswordResetService passwordReset,
                          RefreshTokenService refreshTokens, RefreshCookie refreshCookie) {
        this.authService = authService;
        this.myAccount = myAccount;
        this.passwordReset = passwordReset;
        this.refreshTokens = refreshTokens;
        this.refreshCookie = refreshCookie;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return withRefreshCookie(authService.login(request));
    }

    @PostMapping("/accept-invite")
    public ResponseEntity<AuthResponse> acceptInvite(@Valid @RequestBody AcceptInviteRequest request) {
        return withRefreshCookie(authService.acceptInvite(request.token(), request.password()));
    }

    /** What the sign-in page can offer. The same for everyone. */
    @GetMapping("/options")
    public AuthOptionsResponse options() {
        return new AuthOptionsResponse(passwordReset.available());
    }

    /** Asks for a link to reset a forgotten password. One answer for every email (SER-3). */
    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordReset.request(request.facilityId(), request.email());
    }

    /**
     * Uses that link. It gives no session: they sign in with the new password (SER-7). It also ends the
     * session of whoever is signed in on this browser, as the page said it would, so that doesn't hang on
     * a second request.
     */
    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request,
            @CookieValue(name = RefreshCookie.NAME, required = false) Cookie sent) {
        passwordReset.reset(request.token(), request.password());
        refreshTokens.revoke(Cookies.value(sent), "password-reset-here");
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie.clear().toString()).build();
    }

    /** Their own password, for someone signed in. The other sessions end; this browser gets a new one. */
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/change-password")
    public ResponseEntity<TokenPairResponse> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        return withRefreshCookie(myAccount.changePassword(request.currentPassword(), request.newPassword()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<TokenPairResponse> refresh(
            @CookieValue(name = RefreshCookie.NAME, required = false) Cookie sent) {
        return withRefreshCookie(refreshTokens.refresh(Cookies.value(sent)));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @CookieValue(name = RefreshCookie.NAME, required = false) Cookie sent) {
        refreshTokens.revoke(Cookies.value(sent), "logout");
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, refreshCookie.clear().toString()).body(LOGGED_OUT);
    }

    private <T> ResponseEntity<T> withRefreshCookie(IssuedSession<T> session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie.issue(session.refreshToken()).toString())
                .body(session.body());
    }
}
