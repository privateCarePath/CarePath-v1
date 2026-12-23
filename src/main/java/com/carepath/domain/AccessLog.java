package com.carepath.domain;

import java.time.OffsetDateTime;

import com.carepath.audit.AuditAction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * One {@code access_log} row: who read or wrote which patient, and when. Insert-only
 * ({@link Immutable}; the table's trigger refuses UPDATE and DELETE). Not
 * tenant-filtered: the writer stamps {@code facility_id} from the actor or the file read, and the
 * read path (the clinic's access-log view) filters by it explicitly.
 *
 * <p>{@code actorStaffTypes} is display-only: the grants the actor held when the row
 * was written. It never takes part in an authorization decision.
 */
@Entity
@Immutable
@Table(name = "access_log")
public class AccessLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "actor_type", nullable = false, updatable = false, length = 10)
    private String actorType;

    @Column(name = "user_id", updatable = false)
    private Long userId;

    @Column(name = "staff_role_id", updatable = false)
    private Long staffRoleId;

    @Column(name = "actor_staff_types", updatable = false, length = 120)
    private String actorStaffTypes;

    @Column(name = "patient_account_id", updatable = false)
    private Long patientAccountId;

    @Column(name = "patient_id", updatable = false)
    private Long patientId;

    @Column(name = "person_id", updatable = false)
    private Long personId;

    @Column(name = "action", nullable = false, updatable = false, length = 100)
    private String action;

    @Generated(event = EventType.INSERT)
    @Column(name = "\"timestamp\"", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime timestamp;

    protected AccessLog() {
    }

    public static AccessLog staffAccess(Long facilityId, Long userId, String actorStaffTypes,
                                        Long patientId, Long personId, AuditAction action) {
        AccessLog entry = new AccessLog();
        entry.facilityId = facilityId;
        entry.actorType = "STAFF";
        entry.userId = userId;
        entry.actorStaffTypes = actorStaffTypes;
        entry.patientId = patientId;
        entry.personId = personId;
        entry.action = action.name();
        return entry;
    }

    /** The patient's own read: no staff member, and the portal account that read. */
    public static AccessLog patientAccess(long facilityId, long patientAccountId, long patientId, long personId,
                                          AuditAction action) {
        AccessLog entry = new AccessLog();
        entry.facilityId = facilityId;
        entry.actorType = "PATIENT";
        entry.patientAccountId = patientAccountId;
        entry.patientId = patientId;
        entry.personId = personId;
        entry.action = action.name();
        return entry;
    }

    public Long getId() {
        return id;
    }

    public Long getFacilityId() {
        return facilityId;
    }

    public String getActorType() {
        return actorType;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getStaffRoleId() {
        return staffRoleId;
    }

    public String getActorStaffTypes() {
        return actorStaffTypes;
    }

    public Long getPatientAccountId() {
        return patientAccountId;
    }

    public Long getPatientId() {
        return patientId;
    }

    public Long getPersonId() {
        return personId;
    }

    public String getAction() {
        return action;
    }

    public OffsetDateTime getTimestamp() {
        return timestamp;
    }

    @Override
    public String toString() {
        return "AccessLog[id=" + id + ", action=" + action + ", patientId=" + patientId + "]";
    }
}
