package com.carepath.service;

import java.util.Set;
import java.util.UUID;

import java.time.OffsetDateTime;

import com.carepath.domain.AppUser;
import com.carepath.domain.InviteToken;
import com.carepath.domain.LinkPurpose;
import com.carepath.repository.InviteTokenRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.security.Tokens;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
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
    private final FacilityAdmission admission;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttempts;
    private final StaffAuthorityService staffAuthority;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokens;
    private final SessionStates sessionStates;
    private final InviteTokenRepository invites;
    private final StaffRoleRepository staffRoles;
    private final String dummyHash;

    public AuthService(AppUserRepository users, FacilityAdmission admission, PasswordEncoder passwordEncoder,
                       LoginAttemptService loginAttempts, StaffAuthorityService staffAuthority, JwtService jwtService,
                       RefreshTokenService refreshTokens, SessionStates sessionStates,
                       InviteTokenRepository invites, StaffRoleRepository staffRoles) {
        this.users = users;
        this.admission = admission;
        this.passwordEncoder = passwordEncoder;
        this.loginAttempts = loginAttempts;
        this.staffAuthority = staffAuthority;
        this.jwtService = jwtService;
        this.refreshTokens = refreshTokens;
        this.sessionStates = sessionStates;
        this.invites = invites;
        this.staffRoles = staffRoles;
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
        return session(user, DomainError.INVALID_CREDENTIALS);
    }

    /**
     * Uses a one-time link: an invite (AUTH-R12…R15) or a password link (STP-5 to 9).
     *
     * <ol>
     *   <li>Find the invite by hash, lock its login, and use the invite with one
     *       conditional UPDATE (open, not superseded, not expired). Nothing changed:
     *       400 INVITE_INVALID, the same answer for every reason. The login comes
     *       first, as in a change of password, so the two can't wait for each other.</li>
     *   <li>Under the invite's facility: set the password, which ends every earlier
     *       session, activate the credential, and move its PENDING grants to ACTIVE
     *       with one conditional UPDATE. A password link sets the password of an
     *       active credential and opens nothing.</li>
     *   <li>The facility must admit the activated grants ({@link FacilityAdmission}:
     *       VERIFIED, or PENDING for an admin), else 403 and the whole transaction,
     *       claim included, rolls back: the link still works once it does.</li>
     * </ol>
     * Returns the same body as login, and drops any cached session state after
     * commit (a re-invited user starts clean).
     */
    @Transactional
    public IssuedSession<AuthResponse> acceptInvite(String rawToken, String rawPassword) {
        String hash = Tokens.sha256Hex(rawToken);
        OffsetDateTime now = OffsetDateTime.now();
        InviteToken invite = invites.findByTokenHash(hash).orElseThrow(() -> new DomainException(DomainError.INVITE_INVALID));
        boolean passwordLink = invite.getPurpose() == LinkPurpose.PASSWORD;
        long facilityId = invite.getFacilityId();
        AppUser user;
        try (var scope = TenantScope.bind(facilityId)) {
            user = users.lockById(invite.getUserId()).orElseThrow(() -> new DomainException(DomainError.INVITE_INVALID));
            if (passwordLink && !user.isActive() || invites.claim(hash, now) != 1) {
                throw new DomainException(DomainError.INVITE_INVALID);
            }
            // STP-6: a first password names nobody; one that replaced another names the link's maker.
            Long linkBy = user.getPasswordHash() == null ? null : invite.getIssuedBy();
            user.setPassword(passwordEncoder.encode(rawPassword), now, linkBy);
            user.setActive(true);
            user = users.save(user);
        }
        refreshTokens.endAll(user.getId(), "password set with a link");
        if (!passwordLink) {
            staffRoles.activatePending(user.getId(), facilityId);
        }
        // STP-9: wrong tries before the link must not keep them out after it.
        loginAttempts.recordSuccess(loginAttempts.staffKey(facilityId, user.getEmail()));
        sessionStates.evictStaffAfterCommit(user.getId());
        return session(user, DomainError.INVITE_INVALID);
    }

    /** Issues the access token and refresh token for a credential with at least one ACTIVE grant. */
    public IssuedSession<AuthResponse> session(AppUser user, DomainError whenNoGrant) {
        Set<StaffType> types = staffAuthority.activeStaffTypes(user.getPersonId(), user.getFacilityId());
        if (types.isEmpty()) {
            throw new DomainException(whenNoGrant);
        }
        // After the grants are known: a PENDING clinic admits its admins only. On accept-invite
        // the grants were just activated, and this refusal rolls the claim back with them.
        admission.require(user.getFacilityId(), types);
        String access = jwtService.issueStaff(user.getId(), user.getFacilityId(), user.getPersonId(), types,
                user.getCredentialVersion());
        String refresh = refreshTokens.issueForStaff(user.getId(), user.getFacilityId(), user.getCredentialVersion());
        return new IssuedSession<>(
                new AuthResponse(access, jwtService.ttl().toSeconds(), UserProfileResponse.from(user)), refresh);
    }
}
