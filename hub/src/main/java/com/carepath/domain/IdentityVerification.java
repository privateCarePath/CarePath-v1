package com.carepath.domain;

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
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * One check of a physical national-ID card, or its revocation (D17).
 *
 * <p>Append-only: the application role holds SELECT and INSERT only, and the
 * entity is {@link Immutable}. Not tenant-scoped: the status belongs to the
 * person, not to the clinic that checked.
 *
 * <p>Nothing here is the number or any part of it. {@link #toString()} names the
 * row, its method and its outcome only.
 */
@Entity
@Immutable
@Table(name = "identity_verification")
public class IdentityVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false, updatable = false)
    private Long personId;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 10, updatable = false)
    private VerificationMethod method;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 10, updatable = false)
    private VerificationOutcome outcome;

    @Column(name = "facility_id", updatable = false)
    private Long facilityId;

    @Column(name = "staff_role_id", updatable = false)
    private Long staffRoleId;

    @Column(name = "provider_ref", length = 100, updatable = false)
    private String providerRef;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected IdentityVerification() {
    }

    private IdentityVerification(long personId, VerificationMethod method, VerificationOutcome outcome,
            Long facilityId, Long staffRoleId) {
        this.personId = personId;
        this.method = method;
        this.outcome = outcome;
        this.facilityId = facilityId;
        this.staffRoleId = staffRoleId;
    }

    /** A check, or a revocation, made by a staff member at a clinic desk. */
    public static IdentityVerification atClinic(long personId, VerificationOutcome outcome, long facilityId,
            long staffRoleId) {
        if (outcome == null) {
            throw new IllegalArgumentException("A verification row needs an outcome");
        }
        return new IdentityVerification(personId, VerificationMethod.CLINIC, outcome, facilityId, staffRoleId);
    }

    public Long getId() {
        return id;
    }

    public Long getPersonId() {
        return personId;
    }

    public VerificationMethod getMethod() {
        return method;
    }

    public VerificationOutcome getOutcome() {
        return outcome;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public Long getStaffRoleId() {
        return staffRoleId;
    }

    public String getProviderRef() {
        return providerRef;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "IdentityVerification[id=" + id + ", method=" + method + ", outcome=" + outcome + "]";
    }
}
