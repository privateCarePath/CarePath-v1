package com.carepath.portal;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A hashed, single-use, revocable patient session credential (POR-7). Its own table,
 * cookie and path, so no other realm accepts it.
 */
@Entity
@Table(name = "patient_refresh_token")
public class PatientRefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_account_id", nullable = false, updatable = false)
    private Long patientAccountId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    /** When the patient signed in; carried unchanged through rotations so the cap counts from there. */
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

    protected PatientRefreshToken() {
    }

    public PatientRefreshToken(long patientAccountId, String tokenHash, OffsetDateTime sessionStartedAt,
                                OffsetDateTime issuedAt, OffsetDateTime expiresAt) {
        this.patientAccountId = patientAccountId;
        this.tokenHash = tokenHash;
        this.sessionStartedAt = sessionStartedAt;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
    }

    public boolean isRevoked() {
        return revokedAt != null;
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

    public Long getPatientAccountId() {
        return patientAccountId;
    }

    public OffsetDateTime getSessionStartedAt() {
        return sessionStartedAt;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }
}
