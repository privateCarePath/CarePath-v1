package com.carepath.licence;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * One registration number a doctor sent for checking. Not tenant-filtered, because the operator reads them
 * across clinics: every query names a login, or is the operator's. Its state changes only through the
 * conditional updates of {@link com.carepath.repository.DoctorLicenceRepository}, so two people never
 * decide on one request.
 */
@Entity
@Table(name = "doctor_licence")
public class DoctorLicence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "clinic_id", nullable = false, updatable = false)
    private Long clinicId;

    @Column(name = "app_user_id", nullable = false, updatable = false)
    private Long appUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "syndicate", nullable = false, updatable = false, length = 20)
    private Syndicate syndicate;

    @Column(name = "number", nullable = false, updatable = false, length = 40)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, updatable = false, length = 10)
    private LicenceState state = LicenceState.PENDING;

    @Generated(event = EventType.INSERT)
    @Column(name = "submitted_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime submittedAt;

    @Column(name = "decided_at", insertable = false, updatable = false)
    private OffsetDateTime decidedAt;

    @Column(name = "reason", insertable = false, updatable = false, length = 500)
    private String reason;

    protected DoctorLicence() {
    }

    public DoctorLicence(long clinicId, long appUserId, Syndicate syndicate, String number) {
        this.clinicId = clinicId;
        this.appUserId = appUserId;
        this.syndicate = syndicate;
        this.number = number;
    }

    public Long getId() {
        return id;
    }

    public Long getClinicId() {
        return clinicId;
    }

    public Long getAppUserId() {
        return appUserId;
    }

    public Syndicate getSyndicate() {
        return syndicate;
    }

    public String getNumber() {
        return number;
    }

    public LicenceState getState() {
        return state;
    }

    public OffsetDateTime getSubmittedAt() {
        return submittedAt;
    }

    public OffsetDateTime getDecidedAt() {
        return decidedAt;
    }

    public String getReason() {
        return reason;
    }

    /** Without the number (LIC-7). */
    @Override
    public String toString() {
        return "DoctorLicence[id=" + id + ", appUserId=" + appUserId + ", state=" + state + "]";
    }
}
