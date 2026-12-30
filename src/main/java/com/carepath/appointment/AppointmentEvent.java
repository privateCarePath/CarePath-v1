package com.carepath.appointment;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/** One step of an appointment: from, to, whose list, who and when (QUE-2). Written once and never changed. */
@Entity
@Immutable
@Table(name = "appointment_event")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class AppointmentEvent extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "appointment_id", nullable = false, updatable = false)
    private Long appointmentId;

    /** Null for the booking itself. */
    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", updatable = false, length = 20)
    private AppointmentStatus from;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, updatable = false, length = 20)
    private AppointmentStatus to;

    @Column(name = "doctor_id", nullable = false, updatable = false)
    private Long doctorId;

    @Column(name = "day", nullable = false, updatable = false)
    private LocalDate day;

    @Column(name = "number", nullable = false, updatable = false)
    private int number;

    /** The visit that closed the turn, if one did. */
    @Column(name = "visit_id", updatable = false)
    private Long visitId;

    @Column(name = "by_user", nullable = false, updatable = false)
    private Long byUser;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected AppointmentEvent() {
    }

    /** The step that just brought the appointment to where it is now. */
    AppointmentEvent(Appointment now, AppointmentStatus from, Long visitId, long byUser) {
        this.appointmentId = now.getId();
        this.from = from;
        this.to = now.getStatus();
        this.doctorId = now.getDoctorId();
        this.day = now.getDay();
        this.number = now.getNumber();
        this.visitId = visitId;
        this.byUser = byUser;
    }

    public Long getId() {
        return id;
    }

    public Long getAppointmentId() {
        return appointmentId;
    }

    public AppointmentStatus getFrom() {
        return from;
    }

    public AppointmentStatus getTo() {
        return to;
    }

    public Long getDoctorId() {
        return doctorId;
    }

    public Long getVisitId() {
        return visitId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "AppointmentEvent[id=" + id + ", appointmentId=" + appointmentId + "]";
    }
}
