package com.carepath.visit;

import java.time.OffsetDateTime;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * One clinical encounter at one clinic, or a correction of one. Append-only
 * (VIS-R1): {@link Immutable}, so a change to a managed instance is never
 * flushed, and the table's trigger refuses UPDATE and DELETE besides.
 *
 * <p>A correction is a visit of its own carrying {@code amendsVisitId} and an
 * {@code amendmentReason}. The setters exist only to fill a new row before it is
 * inserted.
 */
@Entity
@Immutable
@Table(name = "visit")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class Visit extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Column(name = "doctor_id", nullable = false, updatable = false)
    private Long doctorId;

    @Column(name = "department_id", updatable = false)
    private Long departmentId;

    @Column(name = "visit_datetime", nullable = false, updatable = false)
    private OffsetDateTime visitDatetime;

    @Column(name = "diagnosis", updatable = false)
    private String diagnosis;

    @Column(name = "notes", updatable = false)
    private String notes;

    @Column(name = "doctor_specialty_snapshot", updatable = false, length = 100)
    private String doctorSpecialtySnapshot;

    @Column(name = "amends_visit_id", updatable = false)
    private Long amendsVisitId;

    @Column(name = "amendment_reason", updatable = false)
    private String amendmentReason;

    @Column(name = "patient_visible", nullable = false, updatable = false)
    private boolean patientVisible = true;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public Long getPatientId() {
        return patientId;
    }

    public void setPatientId(Long patientId) {
        this.patientId = patientId;
    }

    public Long getDoctorId() {
        return doctorId;
    }

    public void setDoctorId(Long doctorId) {
        this.doctorId = doctorId;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public OffsetDateTime getVisitDatetime() {
        return visitDatetime;
    }

    public void setVisitDatetime(OffsetDateTime visitDatetime) {
        this.visitDatetime = visitDatetime;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public void setDiagnosis(String diagnosis) {
        this.diagnosis = diagnosis;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public String getDoctorSpecialtySnapshot() {
        return doctorSpecialtySnapshot;
    }

    public void setDoctorSpecialtySnapshot(String doctorSpecialtySnapshot) {
        this.doctorSpecialtySnapshot = doctorSpecialtySnapshot;
    }

    public Long getAmendsVisitId() {
        return amendsVisitId;
    }

    public void setAmendsVisitId(Long amendsVisitId) {
        this.amendsVisitId = amendsVisitId;
    }

    public String getAmendmentReason() {
        return amendmentReason;
    }

    public void setAmendmentReason(String amendmentReason) {
        this.amendmentReason = amendmentReason;
    }

    public boolean isPatientVisible() {
        return patientVisible;
    }

    public void setPatientVisible(boolean patientVisible) {
        this.patientVisible = patientVisible;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** Ids only: a visit's clinical text never reaches a log line. */
    @Override
    public String toString() {
        return "Visit[id=" + id + ", patientId=" + patientId + ", amendsVisitId=" + amendsVisitId + "]";
    }
}
