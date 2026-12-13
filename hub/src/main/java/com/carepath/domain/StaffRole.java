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

/**
 * One grant of one staff type to one person in one clinic. A grant, not a
 * credential: the credential is {@link AppUser}, the human is {@link Person}.
 * A person with two authorities in one clinic holds two rows, and revoking one
 * leaves the other standing.
 *
 * <p>Deliberately <strong>not</strong> tenant-filtered ({@code clinic_id}, not
 * {@code facility_id}): A2 derives a token's authorities by reading a person's
 * grants across clinics. Every read names a clinic or a person explicitly;
 * {@code StaffRoleRepositoryScopeTest} enforces it (TEN-R8).
 *
 * <p>Status changes are conditional updates in {@code StaffRoleRepository}, never
 * a load-modify-save, so a repeated or concurrent call writes nothing.
 */
@Entity
@Table(name = "staff_role")
public class StaffRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false, updatable = false)
    private Long personId;

    @Column(name = "clinic_id", nullable = false, updatable = false)
    private Long clinicId;

    @Column(name = "app_user_id")
    private Long appUserId;

    @Column(name = "staff_type", nullable = false, length = 20)
    private String staffType;

    @Column(name = "status", nullable = false, length = 20)
    private String status = StaffRoleStatus.PENDING.name();

    @Column(name = "specialty", length = 100)
    private String specialty;

    @Column(name = "job_title", length = 100)
    private String jobTitle;

    @Column(name = "rejected_reason")
    private String rejectedReason;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    public boolean isActive() {
        return StaffRoleStatus.ACTIVE.name().equals(status);
    }

    public boolean isPending() {
        return StaffRoleStatus.PENDING.name().equals(status);
    }

    public StaffType type() {
        return StaffType.valueOf(staffType);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPersonId() {
        return personId;
    }

    public void setPersonId(Long personId) {
        this.personId = personId;
    }

    public Long getClinicId() {
        return clinicId;
    }

    public void setClinicId(Long clinicId) {
        this.clinicId = clinicId;
    }

    public Long getAppUserId() {
        return appUserId;
    }

    public void setAppUserId(Long appUserId) {
        this.appUserId = appUserId;
    }

    public String getStaffType() {
        return staffType;
    }

    public void setStaffType(String staffType) {
        this.staffType = staffType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getSpecialty() {
        return specialty;
    }

    public void setSpecialty(String specialty) {
        this.specialty = specialty;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public void setJobTitle(String jobTitle) {
        this.jobTitle = jobTitle;
    }

    public String getRejectedReason() {
        return rejectedReason;
    }

    public void setRejectedReason(String rejectedReason) {
        this.rejectedReason = rejectedReason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "StaffRole[id=" + id + ", clinicId=" + clinicId + ", type=" + staffType + ", status=" + status + "]";
    }
}
