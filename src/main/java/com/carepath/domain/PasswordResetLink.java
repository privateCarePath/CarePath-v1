package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A single-use link a staff member asked for to reset a forgotten password (SER-5, 6). Only the SHA-256 of
 * the token is stored. Not tenant-scoped: it is found by hash in a public request, and its facility then
 * binds the tenant. A login can have several open: a new one never closes the last, so nobody can kill
 * someone else's link by asking again. Any new password ends them all, through {@link #credentialVersion}.
 */
@Entity
@Table(name = "password_reset_link")
public class PasswordResetLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    /** The login's password version when the link was made. */
    @Column(name = "credential_version", nullable = false, updatable = false)
    private int credentialVersion;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    protected PasswordResetLink() {
    }

    public PasswordResetLink(AppUser login, String tokenHash, OffsetDateTime expiresAt) {
        this.facilityId = login.getFacilityId();
        this.userId = login.getId();
        this.credentialVersion = login.getCredentialVersion();
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public Long getUserId() {
        return userId;
    }

    @Override
    public String toString() {
        return "PasswordResetLink[id=" + id + ", userId=" + userId + "]";
    }
}
