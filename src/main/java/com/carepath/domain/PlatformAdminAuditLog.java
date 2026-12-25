package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import org.hibernate.annotations.Immutable;

/**
 * One platform-admin action. Append-only: the application role holds SELECT and
 * INSERT only, and the entity is {@link Immutable}.
 */
@Entity
@Immutable
@Table(name = "platform_admin_audit_log")
public class PlatformAdminAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "platform_admin_id")
    private Long platformAdminId;

    @Column(name = "facility_id")
    private Long facilityId;

    @Column(name = "action", nullable = false, length = 20)
    private String action;

    @Column(name = "reason")
    private String reason;

    /** The licence request a DOCTOR_* decision was made on; empty for every other action. */
    @Column(name = "doctor_licence_id")
    private Long doctorLicenceId;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected PlatformAdminAuditLog() {
    }

    public PlatformAdminAuditLog(Long platformAdminId, Long facilityId, PlatformAdminAuditAction action, String reason) {
        this.platformAdminId = platformAdminId;
        this.facilityId = facilityId;
        this.action = action.name();
        this.reason = reason;
    }

    public PlatformAdminAuditLog(Long platformAdminId, Long facilityId, PlatformAdminAuditAction action, String reason,
                                 long doctorLicenceId) {
        this(platformAdminId, facilityId, action, reason);
        this.doctorLicenceId = doctorLicenceId;
    }

    public Long getId() {
        return id;
    }

    public Long getPlatformAdminId() {
        return platformAdminId;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public String getAction() {
        return action;
    }

    public String getReason() {
        return reason;
    }

    public Long getDoctorLicenceId() {
        return doctorLicenceId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
