package com.carepath.service;

import java.time.OffsetDateTime;
import java.util.Set;

import com.carepath.domain.AppUser;
import com.carepath.domain.RefreshToken;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.RefreshTokenRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.JwtService;
import com.carepath.security.Tokens;
import com.carepath.tenant.TenantScope;
import com.carepath.web.dto.TokenPairResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rotating staff refresh tokens (AUTH-R19…R21), ported from legacy.
 *
 * <ul>
 *   <li>Only the SHA-256 of a token is stored.</li>
 *   <li>Each refresh consumes its token with one conditional UPDATE and issues a
 *       new one. A token already used, or lost in a race, is a replay: every open
 *       token of that user from the same password is revoked, and the revocation
 *       commits even though the refresh is refused ({@code noRollbackFor}). Tokens
 *       from a later password stay: a device left behind can't end the new session.</li>
 *   <li>A refresh re-reads the credential and its ACTIVE grants, so a revoked type
 *       is gone from the next access token, and an inactive credential gets none.</li>
 *   <li><strong>New (ADR-002 §1.6):</strong> a facility that is no longer VERIFIED
 *       gets 403 instead of a fresh token.</li>
 * </ul>
 */
@Service
public class RefreshTokenService {

    private final RefreshTokenRepository tokens;
    private final AppUserRepository users;
    private final FacilityAdmission admission;
    private final StaffAuthorityService staffAuthority;
    private final JwtService jwtService;
    private final CarePathSecurityProperties properties;

    public RefreshTokenService(RefreshTokenRepository tokens, AppUserRepository users, FacilityAdmission admission,
                               StaffAuthorityService staffAuthority, JwtService jwtService,
                               CarePathSecurityProperties properties) {
        this.tokens = tokens;
        this.users = users;
        this.admission = admission;
        this.staffAuthority = staffAuthority;
        this.jwtService = jwtService;
        this.properties = properties;
    }

    /**
     * Issues a new refresh token and returns the raw value (the database keeps only its hash).
     * {@code credentialVersion} is that of the login as the caller read it: if the password changes
     * meanwhile, this token never renews.
     */
    @Transactional
    public String issueForStaff(long userId, long facilityId, int credentialVersion) {
        String raw = Tokens.newOpaqueToken();
        OffsetDateTime now = OffsetDateTime.now();
        RefreshToken token = new RefreshToken();
        token.setUserId(userId);
        token.setFacilityId(facilityId);
        token.setCredentialVersion(credentialVersion);
        token.setTokenHash(Tokens.sha256Hex(raw));
        token.setIssuedAt(now);
        token.setExpiresAt(now.plus(properties.getJwt().getRefreshTtl()));
        tokens.save(token);
        return raw;
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public IssuedSession<TokenPairResponse> refresh(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }
        OffsetDateTime now = OffsetDateTime.now();
        RefreshToken existing = tokens.findByTokenHash(Tokens.sha256Hex(rawToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        if (existing.isUsed()) {
            revokeFamily(existing, now);
            throw new InvalidRefreshTokenException();
        }
        if (!existing.isUsable(now)) {
            throw new InvalidRefreshTokenException();
        }
        if (tokens.claim(existing.getId(), now) != 1) {
            // Lost a race with a concurrent refresh of the same token: a replay.
            revokeFamily(existing, now);
            throw new InvalidRefreshTokenException();
        }
        return refreshStaff(existing.getUserId(), existing.getFacilityId(), existing.getCredentialVersion());
    }

    private IssuedSession<TokenPairResponse> refreshStaff(long userId, long facilityId, int credentialVersion) {
        AppUser user;
        try (var scope = TenantScope.bind(facilityId)) {
            user = users.findById(userId).filter(AppUser::isActive)
                    .filter(login -> login.getCredentialVersion() == credentialVersion)
                    .orElseThrow(InvalidRefreshTokenException::new);
        }
        Set<StaffType> types = staffAuthority.activeStaffTypes(user.getPersonId(), facilityId);
        if (types.isEmpty()) {
            throw new InvalidRefreshTokenException();
        }
        admission.require(facilityId, types);
        String access = jwtService.issueStaff(userId, facilityId, user.getPersonId(), types, credentialVersion);
        return new IssuedSession<>(new TokenPairResponse(access, jwtService.ttl().toSeconds()),
                issueForStaff(userId, facilityId, credentialVersion));
    }

    /** Logout: revokes this token if it exists; never says whether it did. */
    @Transactional
    public void revoke(String rawToken, String reason) {
        if (rawToken != null && !rawToken.isBlank()) {
            tokens.revokeByHash(Tokens.sha256Hex(rawToken), OffsetDateTime.now(), reason);
        }
    }

    /** Ends every session of a login: its password was set. */
    @Transactional
    public void endAll(long userId, String reason) {
        tokens.revokeAllForUser(userId, OffsetDateTime.now(), reason);
    }

    private void revokeFamily(RefreshToken replayed, OffsetDateTime now) {
        tokens.revokeFamily(replayed.getUserId(), replayed.getCredentialVersion(), now, "refresh token reuse detected");
    }
}
