package com.carepath.service;

import java.util.Set;
import java.util.UUID;

import com.carepath.domain.AppUser;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.security.JwtService;
import com.carepath.tenant.TenantScope;
import com.carepath.web.dto.AuthResponse;
import com.carepath.web.dto.LoginRequest;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff sign-in, ported from legacy {@code AuthService.login} (invite acceptance
 * joins in Task 6).
 *
 * <p>Order, as legacy: lockout first (AUTH-R7), then the credential lookup, then
 * the password, then {@code active}. Every failure among those costs one BCrypt
 * check (a dummy hash when there is no usable one) and gets the same 401
 * (AUTH-R9). Then the facility must be VERIFIED (403, AUTH-R10), and the person
 * must hold an ACTIVE grant there, else the same 401 (AUTH-R11).
 *
 * <p>The lookup runs under {@code TenantScope.bind(facilityId)}: the request has
 * no tenant, and the tenant-scoped repository fails closed without one (A0 carry).
 * The email is normalised first (R6).
 */
@Service
public class AuthService {

    private final AppUserRepository users;
    private final FacilityRepository facilities;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttempts;
    private final StaffAuthorityService staffAuthority;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokens;
    private final SessionStates sessionStates;
    private final String dummyHash;

    public AuthService(AppUserRepository users, FacilityRepository facilities, PasswordEncoder passwordEncoder,
                       LoginAttemptService loginAttempts, StaffAuthorityService staffAuthority, JwtService jwtService,
                       RefreshTokenService refreshTokens, SessionStates sessionStates) {
        this.users = users;
        this.facilities = facilities;
        this.passwordEncoder = passwordEncoder;
        this.loginAttempts = loginAttempts;
        this.staffAuthority = staffAuthority;
        this.jwtService = jwtService;
        this.refreshTokens = refreshTokens;
        this.sessionStates = sessionStates;
        this.dummyHash = passwordEncoder.encode("no-such-account-" + UUID.randomUUID());
    }

    @Transactional
    public IssuedSession<AuthResponse> login(LoginRequest request) {
        String email = PersonIdentityService.normalizeEmail(request.email());
        long facilityId = request.facilityId();
        String lockoutKey = loginAttempts.staffKey(facilityId, email);
        loginAttempts.assertNotLocked(lockoutKey);

        AppUser user;
        try (var scope = TenantScope.bind(facilityId)) {
            user = users.findByEmail(email).orElse(null);
        }
        String hash = user == null || user.getPasswordHash() == null ? dummyHash : user.getPasswordHash();
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (user == null || user.getPasswordHash() == null || !passwordMatches || !user.isActive()) {
            loginAttempts.recordFailure(lockoutKey);
            throw new DomainException(DomainError.INVALID_CREDENTIALS);
        }
        loginAttempts.recordSuccess(lockoutKey);

        if (!facilities.findById(facilityId).map(f -> f.isVerified()).orElse(false)) {
            throw new DomainException(DomainError.FACILITY_NOT_VERIFIED);
        }
        return session(user, DomainError.INVALID_CREDENTIALS);
    }

    /** Issues the access token and refresh token for a credential with at least one ACTIVE grant. */
    IssuedSession<AuthResponse> session(AppUser user, DomainError whenNoGrant) {
        Set<StaffType> types = staffAuthority.activeStaffTypes(user.getPersonId(), user.getFacilityId());
        if (types.isEmpty()) {
            throw new DomainException(whenNoGrant);
        }
        String access = jwtService.issueStaff(user.getId(), user.getFacilityId(), user.getPersonId(), types);
        String refresh = refreshTokens.issueForStaff(user.getId(), user.getFacilityId());
        return new IssuedSession<>(
                new AuthResponse(access, jwtService.ttl().toSeconds(), UserProfileResponse.from(user)), refresh);
    }
}
