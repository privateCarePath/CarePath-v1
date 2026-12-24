package com.carepath.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * A staff credential, always in exactly one facility. Tenant-scoped.
 *
 * <p>Authority is <strong>not</strong> on this row: it comes from the person's
 * ACTIVE {@link StaffRole} grants. Legacy {@code role} and {@code license_number}
 * are gone (D12).
 *
 * <p>{@code passwordHash} is null for an invited user until the invite is
 * accepted (A2); the schema requires a hash on every active user.
 */
@Entity
@Table(name = "app_user")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class AppUser extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id")
    private Long personId;

    @Column(name = "department_id")
    private Long departmentId;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    /** Lower-case (R6); the schema enforces it. Unique per facility. */
    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @JsonIgnore
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** Goes up with every password set. A session given for an older one is refused (STP-7). */
    @JsonIgnore
    @Column(name = "credential_version", nullable = false)
    private int credentialVersion;

    /** Null for a password set before V17. */
    @JsonIgnore
    @Column(name = "password_changed_at")
    private OffsetDateTime passwordChangedAt;

    /** The login that made the link the current password was set with, if one was (STP-6). */
    @JsonIgnore
    @Column(name = "password_link_by")
    private Long passwordLinkBy;

    /** When this person typed the code sent to {@link #email}; null until then (SER-1). */
    @JsonIgnore
    @Column(name = "email_confirmed_at")
    private OffsetDateTime emailConfirmedAt;

    @Column(name = "specialty", length = 100)
    private String specialty;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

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

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    /**
     * The only way a password is set, so none can be set without ending the sessions of the one
     * before. {@code linkBy} is the login that made the link it was set with, or null.
     */
    public void setPassword(String newPasswordHash, OffsetDateTime now, Long linkBy) {
        this.passwordHash = newPasswordHash;
        this.credentialVersion++;
        this.passwordChangedAt = now;
        this.passwordLinkBy = linkBy;
    }

    public int getCredentialVersion() {
        return credentialVersion;
    }

    public OffsetDateTime getPasswordChangedAt() {
        return passwordChangedAt;
    }

    public Long getPasswordLinkBy() {
        return passwordLinkBy;
    }

    @JsonIgnore
    public boolean isEmailConfirmed() {
        return emailConfirmedAt != null;
    }

    public void confirmEmail(OffsetDateTime now) {
        this.emailConfirmedAt = now;
    }

    public String getSpecialty() {
        return specialty;
    }

    public void setSpecialty(String specialty) {
        this.specialty = specialty;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** Id only: the name, email and password hash never reach a log. */
    @Override
    public String toString() {
        return "AppUser[id=" + id + "]";
    }
}
