package com.carepath.service;

import java.time.OffsetDateTime;

import com.carepath.domain.PlatformAdmin;
import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.domain.PlatformRefreshToken;
import com.carepath.repository.PlatformAdminRepository;
import com.carepath.repository.PlatformRefreshTokenRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.JwtService;
import com.carepath.security.Tokens;
import com.carepath.web.dto.PlatformSessionResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform operator's rotating refresh tokens (disadvantage #6), on the staff
 * pattern ({@link RefreshTokenService}) but in their own table and cookie.
 *
 * <ul>
 *   <li>Only the SHA-256 of a token is stored.</li>
 *   <li>A token expires at {@code min(issued + access TTL + idle, sessionStarted + cap)}:
 *       30 minutes after the operator's last possible use with the access token issued with
 *       it, or 8 hours after sign-in, whichever comes first.</li>
 *   <li>A refresh first takes a transaction-scoped advisory lock for the operator (the app
 *       role may not lock the platform_admin row), so two refreshes of one operator run
 *       one at a time. It then consumes its token with one conditional UPDATE. A token
 *       already used, or lost in a race, is a replay: every open token of the operator
 *       is revoked and audited, and that commits though the refresh is refused.</li>
 *   <li>A refresh re-reads the operator: an inactive account gets nothing.</li>
 * </ul>
 */
@Service
public class PlatformSessionService {

    private final PlatformRefreshTokenRepository tokens;
    private final PlatformAdminRepository admins;
    private final PlatformAdminAuditWriter audit;
    private final JwtService jwtService;
    private final CarePathSecurityProperties properties;

    public PlatformSessionService(PlatformRefreshTokenRepository tokens, PlatformAdminRepository admins,
                                  PlatformAdminAuditWriter audit, JwtService jwtService,
                                  CarePathSecurityProperties properties) {
        this.tokens = tokens;
        this.admins = admins;
        this.audit = audit;
        this.jwtService = jwtService;
        this.properties = properties;
    }

    /** A raw refresh token (the database keeps only its hash) and when it expires. */
    public record IssuedToken(String raw, OffsetDateTime expiresAt) {

        @Override
        public String toString() {
            return "IssuedToken[raw=[REDACTED], expiresAt=" + expiresAt + "]";
        }
    }

    /** Issues a token for a session that started at {@code sessionStartedAt}. */
    @Transactional
    public IssuedToken issue(long adminId, OffsetDateTime sessionStartedAt) {
        OffsetDateTime now = OffsetDateTime.now();
        // The idle window starts when this session's access token lapses: activity until then
        // needs no refresh, so counting from now would end the session up to one access TTL early.
        OffsetDateTime idle = now.plus(jwtService.ttl()).plus(properties.getPlatform().getRefreshIdle());
        OffsetDateTime cap = sessionStartedAt.plus(properties.getPlatform().getSessionMax());
        OffsetDateTime expiresAt = idle.isBefore(cap) ? idle : cap;
        String raw = Tokens.newOpaqueToken();
        tokens.save(new PlatformRefreshToken(adminId, Tokens.sha256Hex(raw), sessionStartedAt, now, expiresAt));
        return new IssuedToken(raw, expiresAt);
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public IssuedPlatformSession<PlatformSessionResponse> refresh(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }
        PlatformRefreshToken existing = tokens.findByTokenHash(Tokens.sha256Hex(rawToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        long adminId = existing.getPlatformAdminId();
        admins.lockRefreshes(adminId);
        OffsetDateTime now = OffsetDateTime.now();
        if (existing.isUsed()) {
            replay(adminId, now);
        }
        if (!existing.isUsable(now)) {
            throw new InvalidRefreshTokenException();
        }
        if (tokens.claim(existing.getId(), now) != 1) {
            // Used meanwhile by a refresh that held the lock first: a replay.
            replay(adminId, now);
        }
        PlatformAdmin admin = admins.findById(adminId).filter(PlatformAdmin::isActive)
                .orElseThrow(InvalidRefreshTokenException::new);
        IssuedToken next = issue(adminId, existing.getSessionStartedAt());
        PlatformSessionResponse body = new PlatformSessionResponse(jwtService.issuePlatformAdmin(adminId),
                jwtService.ttl().toSeconds(), admin.getEmail());
        return new IssuedPlatformSession<>(body, next.raw(), next.expiresAt());
    }

    /** Sign-out: revokes this token if it is open, audits it, and never says whether it was. */
    @Transactional
    public void revoke(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        String hash = Tokens.sha256Hex(rawToken);
        tokens.findByTokenHash(hash).ifPresent(token -> {
            if (tokens.revokeByHash(hash, OffsetDateTime.now(), "logout") == 1) {
                audit.recordSession(PlatformAdminAuditAction.LOGOUT, token.getPlatformAdminId(), null);
            }
        });
    }

    private void replay(long adminId, OffsetDateTime now) {
        tokens.revokeAllForAdmin(adminId, now, "refresh token reuse detected");
        audit.recordSession(PlatformAdminAuditAction.REFRESH_REUSE, adminId, "refresh token reuse detected");
        throw new InvalidRefreshTokenException();
    }
}
