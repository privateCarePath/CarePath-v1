package com.carepath.web;

import java.util.Map;

import jakarta.validation.Valid;

import com.carepath.security.RefreshCookie;
import com.carepath.service.AuthService;
import com.carepath.service.MyAccountService;
import com.carepath.service.IssuedSession;
import com.carepath.service.RefreshTokenService;
import com.carepath.web.dto.ChangePasswordRequest;
import com.carepath.web.dto.AcceptInviteRequest;
import com.carepath.web.dto.AuthResponse;
import com.carepath.web.dto.LoginRequest;
import com.carepath.web.dto.TokenPairResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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
    private final RefreshTokenService refreshTokens;
    private final RefreshCookie refreshCookie;

    public AuthController(AuthService authService, MyAccountService myAccount, RefreshTokenService refreshTokens,
                          RefreshCookie refreshCookie) {
        this.authService = authService;
        this.myAccount = myAccount;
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

    /** Their own password, for someone signed in. The other sessions end; this browser gets a new one. */
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/change-password")
    public ResponseEntity<TokenPairResponse> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        return withRefreshCookie(myAccount.changePassword(request.currentPassword(), request.newPassword()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<TokenPairResponse> refresh(
            @CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken) {
        return withRefreshCookie(refreshTokens.refresh(refreshToken));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken) {
        refreshTokens.revoke(refreshToken, "logout");
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, refreshCookie.clear().toString()).body(LOGGED_OUT);
    }

    private <T> ResponseEntity<T> withRefreshCookie(IssuedSession<T> session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie.issue(session.refreshToken()).toString())
                .body(session.body());
    }
}
