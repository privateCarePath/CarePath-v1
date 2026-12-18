package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A hashed, single-use, revocable platform-operator session credential
 * (disadvantage #6). Kept apart from the staff {@link RefreshToken}: a separate
 * table, cookie and path, so neither realm accepts the other's token.
 */
@Entity
@Table(name = "platform_refresh_token")
public class PlatformRefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "platform_admin_id", nullable = false, updatable = false)
    private Long platformAdminId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    /** When the operator signed in; carried unchanged through rotations so the cap counts from there. */
    @Column(name = "session_started_at", nullable = false, updatable = false)
    private OffsetDateTime sessionStartedAt;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private OffsetDateTime issuedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @Column(name = "revoked_reason", length = 100)
    private String revokedReason;

    protected PlatformRefreshToken() {
    }

    public PlatformRefreshToken(long platformAdminId, String tokenHash, OffsetDateTime sessionStartedAt,
                                OffsetDateTime issuedAt, OffsetDateTime expiresAt) {
        this.platformAdminId = platformAdminId;
        this.tokenHash = tokenHash;
        this.sessionStartedAt = sessionStartedAt;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
    }

    public boolean isUsed() {
        return usedAt != null;
    }

    /** Not revoked and not expired (a used token is a replay, checked separately). */
    public boolean isUsable(OffsetDateTime now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public Long getId() {
        return id;
    }

    public Long getPlatformAdminId() {
        return platformAdminId;
    }

    public OffsetDateTime getSessionStartedAt() {
        return sessionStartedAt;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }
}
