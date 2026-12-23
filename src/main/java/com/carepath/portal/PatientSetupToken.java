package com.carepath.portal;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A single-use, 72-hour link to set a portal account's email and password (POR-4). Only
 * the SHA-256 is stored. It remembers the clinic file it was given for: finishing setup
 * opens that clinic's visits and no other's.
 */
@Entity
@Table(name = "patient_setup_token")
public class PatientSetupToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_account_id", nullable = false, updatable = false)
    private Long patientAccountId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "created_by_staff_role_id", nullable = false, updatable = false)
    private Long createdByStaffRoleId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "superseded_at")
    private OffsetDateTime supersededAt;

    protected PatientSetupToken() {
    }

    public PatientSetupToken(long patientAccountId, long patientId, long facilityId, long createdByStaffRoleId,
                             String tokenHash, OffsetDateTime expiresAt) {
        this.patientAccountId = patientAccountId;
        this.patientId = patientId;
        this.facilityId = facilityId;
        this.createdByStaffRoleId = createdByStaffRoleId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    /** Not used, not replaced and not expired. */
    public boolean isOpen(OffsetDateTime now) {
        return usedAt == null && supersededAt == null && expiresAt.isAfter(now);
    }

    public Long getId() {
        return id;
    }

    public Long getPatientAccountId() {
        return patientAccountId;
    }

    public Long getPatientId() {
        return patientId;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public Long getCreatedByStaffRoleId() {
        return createdByStaffRoleId;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    @Override
    public String toString() {
        return "PatientSetupToken[id=" + id + "]";
    }
}
