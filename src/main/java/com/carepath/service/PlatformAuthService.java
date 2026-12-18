package com.carepath.service;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.carepath.domain.PlatformAdmin;
import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.repository.PlatformAdminRepository;
import com.carepath.security.JwtService;
import com.carepath.web.dto.PlatformAdminAuthResponse;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Platform sign-in (STF-R12), ported from legacy {@code PlatformAdminService.login}.
 *
 * <p>The most privileged sign-in in the system, so: lockout first (keyed on the
 * submitted email, so an unknown address locks like a real one), dummy BCrypt for
 * an unknown account, password before {@code active}, one uniform 401, and an
 * audit row for every outcome with a reason. The audit row is written in its own
 * transaction ({@code REQUIRES_NEW}), so a refused sign-in still leaves it. A
 * successful sign-in also starts a refresh-token session ({@link PlatformSessionService}),
 * so a reload does not sign the operator out (disadvantage #6).
 */
@Service
public class PlatformAuthService {

    private final PlatformAdminRepository admins;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttempts;
    private final PlatformAdminAuditWriter audit;
    private final JwtService jwtService;
    private final PlatformSessionService sessions;
    private final String dummyHash;

    public PlatformAuthService(PlatformAdminRepository admins, PasswordEncoder passwordEncoder,
                               LoginAttemptService loginAttempts, PlatformAdminAuditWriter audit, JwtService jwtService,
                               PlatformSessionService sessions) {
        this.admins = admins;
        this.passwordEncoder = passwordEncoder;
        this.loginAttempts = loginAttempts;
        this.audit = audit;
        this.jwtService = jwtService;
        this.sessions = sessions;
        this.dummyHash = passwordEncoder.encode("no-such-operator-" + UUID.randomUUID());
    }

    public IssuedPlatformSession<PlatformAdminAuthResponse> login(String rawEmail, String password) {
        String email = PersonIdentityService.normalizeEmail(rawEmail);
        String lockoutKey = loginAttempts.platformKey(email);
        try {
            loginAttempts.assertNotLocked(lockoutKey);
        } catch (AccountLockedException locked) {
            audit.recordSession(PlatformAdminAuditAction.LOGIN_FAILED, null, "locked out");
            throw locked;
        }
        PlatformAdmin admin = admins.findByEmail(email).orElse(null);
        if (admin == null) {
            passwordEncoder.matches(password, dummyHash);
            refuse(lockoutKey, null, "unknown account");
        }
        boolean passwordMatches = passwordEncoder.matches(password, admin.getPasswordHash());
        if (!passwordMatches || !admin.isActive()) {
            refuse(lockoutKey, admin.getId(), passwordMatches ? "inactive account" : "wrong password");
        }
        loginAttempts.recordSuccess(lockoutKey);
        audit.recordSession(PlatformAdminAuditAction.LOGIN_SUCCEEDED, admin.getId(), null);
        PlatformAdminAuthResponse body = new PlatformAdminAuthResponse(jwtService.issuePlatformAdmin(admin.getId()),
                jwtService.ttl().toSeconds());
        PlatformSessionService.IssuedToken refresh = sessions.issue(admin.getId(), OffsetDateTime.now());
        return new IssuedPlatformSession<>(body, refresh.raw(), refresh.expiresAt());
    }

    private void refuse(String lockoutKey, Long platformAdminId, String reason) {
        loginAttempts.recordFailure(lockoutKey);
        audit.recordSession(PlatformAdminAuditAction.LOGIN_FAILED, platformAdminId, reason);
        throw new DomainException(DomainError.INVALID_CREDENTIALS);
    }
}
