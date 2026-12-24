package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A hashed, single-use, revocable staff session credential (AUTH-R19). Not
 * tenant-scoped: a refresh arrives with no tenant and is found by its hash; its
 * {@code facilityId} then binds the tenant. STAFF only until A7 (D16).
 */
@Entity
@Table(name = "refresh_token")
public class RefreshToken {

    public static final String STAFF = "STAFF";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "subject_type", nullable = false, updatable = false, length = 10)
    private String subjectType = STAFF;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private OffsetDateTime issuedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    /** The login's password version this session was given for. */
    @Column(name = "credential_version", nullable = false, updatable = false)
    private int credentialVersion;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @Column(name = "revoked_reason", length = 100)
    private String revokedReason;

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

    public String getSubjectType() {
        return subjectType;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public void setFacilityId(Long facilityId) {
        this.facilityId = facilityId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public OffsetDateTime getIssuedAt() {
        return issuedAt;
    }

    public void setIssuedAt(OffsetDateTime issuedAt) {
        this.issuedAt = issuedAt;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public int getCredentialVersion() {
        return credentialVersion;
    }

    public void setCredentialVersion(int credentialVersion) {
        this.credentialVersion = credentialVersion;
    }

    public OffsetDateTime getUsedAt() {
        return usedAt;
    }

    public OffsetDateTime getRevokedAt() {
        return revokedAt;
    }

    public String getRevokedReason() {
        return revokedReason;
    }

    @Override
    public String toString() {
        return "RefreshToken[id=" + id + ", userId=" + userId + "]";
    }
}
