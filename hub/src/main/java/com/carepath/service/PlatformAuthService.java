package com.carepath.service;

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
 * transaction ({@code REQUIRES_NEW}), so a refused sign-in still leaves it. No
 * refresh token: the operator signs in again after 15 minutes (legacy).
 */
@Service
public class PlatformAuthService {

    private final PlatformAdminRepository admins;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttempts;
    private final PlatformAdminAuditWriter audit;
    private final JwtService jwtService;
    private final String dummyHash;

    public PlatformAuthService(PlatformAdminRepository admins, PasswordEncoder passwordEncoder,
                               LoginAttemptService loginAttempts, PlatformAdminAuditWriter audit, JwtService jwtService) {
        this.admins = admins;
        this.passwordEncoder = passwordEncoder;
        this.loginAttempts = loginAttempts;
        this.audit = audit;
        this.jwtService = jwtService;
        this.dummyHash = passwordEncoder.encode("no-such-operator-" + UUID.randomUUID());
    }

    public PlatformAdminAuthResponse login(String rawEmail, String password) {
        String email = PersonIdentityService.normalizeEmail(rawEmail);
        String lockoutKey = loginAttempts.platformKey(email);
        try {
            loginAttempts.assertNotLocked(lockoutKey);
        } catch (AccountLockedException locked) {
            audit.recordLogin(PlatformAdminAuditAction.LOGIN_FAILED, null, "locked out");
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
        audit.recordLogin(PlatformAdminAuditAction.LOGIN_SUCCEEDED, admin.getId(), null);
        return new PlatformAdminAuthResponse(jwtService.issuePlatformAdmin(admin.getId()), jwtService.ttl().toSeconds());
    }

    private void refuse(String lockoutKey, Long platformAdminId, String reason) {
        loginAttempts.recordFailure(lockoutKey);
        audit.recordLogin(PlatformAdminAuditAction.LOGIN_FAILED, platformAdminId, reason);
        throw new DomainException(DomainError.INVALID_CREDENTIALS);
    }
}
