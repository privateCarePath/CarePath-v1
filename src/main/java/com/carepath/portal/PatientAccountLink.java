package com.carepath.portal;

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
 * Lets a portal account see one clinic's file on its person (POR-3). At most one active
 * link per file (ux_patient_account_link_active). Unlinked by an UPDATE in the
 * repository, never deleted.
 */
@Entity
@Table(name = "patient_account_link")
public class PatientAccountLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_account_id", nullable = false, updatable = false)
    private Long patientAccountId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "linked_by_staff_role_id", nullable = false, updatable = false)
    private Long linkedByStaffRoleId;

    @Generated(event = EventType.INSERT)
    @Column(name = "linked_at", nullable = false, updatable = false)
    private OffsetDateTime linkedAt;

    @Column(name = "unlinked_at")
    private OffsetDateTime unlinkedAt;

    @Column(name = "unlinked_by_staff_role_id")
    private Long unlinkedByStaffRoleId;

    @Column(name = "unlink_reason", length = 500)
    private String unlinkReason;

    protected PatientAccountLink() {
    }

    public PatientAccountLink(long patientAccountId, long patientId, long facilityId, long linkedByStaffRoleId) {
        this.patientAccountId = patientAccountId;
        this.patientId = patientId;
        this.facilityId = facilityId;
        this.linkedByStaffRoleId = linkedByStaffRoleId;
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
}
