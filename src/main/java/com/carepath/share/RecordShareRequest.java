package com.carepath.share;

import java.time.Duration;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * The code on the doctor's screen (SHR-3). Only the SHA-256 of its token is stored. It remembers the doctor role,
 * the licence decision and the password it was asked under, because the share it becomes ends with any of them.
 */
@Entity
@Table(name = "record_share_request")
public class RecordShareRequest {

    static final Duration WORKS_FOR = Duration.ofMinutes(5);
    /** Counted from the request, so that the time the patient reads is the time the share ends. */
    static final Duration SHARED_FOR = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Column(name = "app_user_id", nullable = false, updatable = false)
    private Long appUserId;

    @Column(name = "staff_role_id", nullable = false, updatable = false)
    private Long staffRoleId;

    @Column(name = "doctor_licence_id", nullable = false, updatable = false)
    private Long doctorLicenceId;

    @Column(name = "doctor_credential_version", nullable = false, updatable = false)
    private int doctorCredentialVersion;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "refused_at")
    private OffsetDateTime refusedAt;

    @Column(name = "replaced_at")
    private OffsetDateTime replacedAt;

    protected RecordShareRequest() {
    }

    RecordShareRequest(long facilityId, long patientId, long appUserId, long staffRoleId, long doctorLicenceId,
                       int doctorCredentialVersion, String tokenHash, OffsetDateTime now) {
        this.facilityId = facilityId;
        this.patientId = patientId;
        this.appUserId = appUserId;
        this.staffRoleId = staffRoleId;
        this.doctorLicenceId = doctorLicenceId;
        this.doctorCredentialVersion = doctorCredentialVersion;
        this.tokenHash = tokenHash;
        this.createdAt = now;
        this.expiresAt = now.plus(WORKS_FOR);
    }

    public Long getId() {
        return id;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public Long getPatientId() {
        return patientId;
    }

    public Long getAppUserId() {
        return appUserId;
    }

    public Long getStaffRoleId() {
        return staffRoleId;
    }

    public Long getDoctorLicenceId() {
        return doctorLicenceId;
    }

    public int getDoctorCredentialVersion() {
        return doctorCredentialVersion;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    /** When a share made from this request ends. */
    public OffsetDateTime shareUntil() {
        return createdAt.plus(SHARED_FOR);
    }

    void use(OffsetDateTime now) {
        this.usedAt = now;
    }

    void refuse(OffsetDateTime now) {
        this.refusedAt = now;
    }

    @Override
    public String toString() {
        return "RecordShareRequest[id=" + id + "]";
    }
}
