package com.carepath.portal;

import java.time.OffsetDateTime;

import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PatientRefreshTokenRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.JwtService;
import com.carepath.security.Tokens;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.InvalidRefreshTokenException;
import com.carepath.web.dto.PortalAuthResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The patient's rotating refresh tokens (POR-7), on the platform operator's pattern but in
 * their own table and cookie.
 *
 * <ul>
 *   <li>Only the SHA-256 of a token is stored.</li>
 *   <li>A token expires at {@code min(issued + access TTL + idle, sessionStarted + cap)}.</li>
 *   <li>Everything here that issues or refreshes takes the account's lock first and only then
 *       reads, so it sees what a setup or another refresh just committed.</li>
 *   <li>A token already used is a replay: every open token of the account is revoked, and that
 *       commits though the refresh is refused. A token a new password or a sign-out already
 *       revoked is simply refused, so a device left behind cannot end the new session.</li>
 * </ul>
 */
@Service
public class PatientSessionService {

    private final PatientRefreshTokenRepository tokens;
    private final PatientAccountRepository accounts;
    private final JwtService jwtService;
    private final CarePathSecurityProperties properties;

    public PatientSessionService(PatientRefreshTokenRepository tokens, PatientAccountRepository accounts,
                                 JwtService jwtService, CarePathSecurityProperties properties) {
        this.tokens = tokens;
        this.accounts = accounts;
        this.jwtService = jwtService;
        this.properties = properties;
    }

    /**
     * Starts a session for a password that was just checked against {@code checkedHash}. If the
     * password changed meanwhile, the sign-in is refused like any wrong password.
     */
    @Transactional
    public IssuedPatientSession open(long accountId, String checkedHash) {
        accounts.lock(accountId);
        PatientAccount open = accounts.findById(accountId)
                .filter(account -> account.isActive() && account.getPasswordHash().equals(checkedHash))
                .orElseThrow(() -> new DomainException(DomainError.INVALID_CREDENTIALS));
        return issue(open, OffsetDateTime.now());
    }

    /** Issues tokens for a session that started at {@code sessionStartedAt}. The caller holds the account's lock. */
    @Transactional
    public IssuedPatientSession issue(PatientAccount account, OffsetDateTime sessionStartedAt) {
        OffsetDateTime now = OffsetDateTime.now();
        // The idle window starts when this session's access token lapses, as on the platform realm.
        OffsetDateTime idle = now.plus(jwtService.ttl()).plus(properties.getPatient().getRefreshIdle());
        OffsetDateTime cap = sessionStartedAt.plus(properties.getPatient().getSessionMax());
        OffsetDateTime expiresAt = idle.isBefore(cap) ? idle : cap;
        String raw = Tokens.newOpaqueToken();
        tokens.save(new PatientRefreshToken(account.getId(), Tokens.sha256Hex(raw), sessionStartedAt, now, expiresAt));
        return new IssuedPatientSession(
                new PortalAuthResponse(jwtService.issuePatient(account.getId(), account.getCredentialVersion()),
                        jwtService.ttl().toSeconds()), raw, expiresAt);
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public IssuedPatientSession refresh(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }
        String hash = Tokens.sha256Hex(rawToken);
        long accountId = tokens.findAccountIdByTokenHash(hash).orElseThrow(InvalidRefreshTokenException::new);
        accounts.lock(accountId);
        OffsetDateTime now = OffsetDateTime.now();
        PatientRefreshToken existing = tokens.findByTokenHash(hash).orElseThrow(InvalidRefreshTokenException::new);
        if (existing.isUsed() && !existing.isRevoked()) {
            revokeAll(accountId, "refresh token reuse detected");
            throw new InvalidRefreshTokenException();
        }
        // Under the lock only a sign-out can still get between these two, and it wins.
        if (!existing.isUsable(now) || tokens.claim(existing.getId(), now) != 1) {
            throw new InvalidRefreshTokenException();
        }
        PatientAccount account = accounts.findById(accountId).filter(PatientAccount::isActive)
                .orElseThrow(InvalidRefreshTokenException::new);
        return issue(account, existing.getSessionStartedAt());
    }

    /** Sign-out: revokes this token if it is open, and never says whether it was. */
    @Transactional
    public void revoke(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) {
            tokens.revokeByHash(Tokens.sha256Hex(rawToken), OffsetDateTime.now(), "logout");
        }
    }

    @Transactional
    public void revokeAll(long accountId, String reason) {
        tokens.revokeAllForAccount(accountId, OffsetDateTime.now(), reason);
    }
}
