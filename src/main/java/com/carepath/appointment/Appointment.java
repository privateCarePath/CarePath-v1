package com.carepath.appointment;

import java.time.LocalDate;
import java.time.LocalTime;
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

/**
 * One booking for a doctor and a clinic day. It names a patient's file, or, until they first arrive, only the
 * name and mobile they gave by phone (APT-2, APT-5). Changed in place and never deleted.
 */
@Entity
@Table(name = "appointment")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class Appointment extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "doctor_id", nullable = false)
    private Long doctorId;

    @Column(name = "day", nullable = false)
    private LocalDate day;

    /** The turn in that doctor's day. */
    @Column(name = "number", nullable = false)
    private int number;

    @Column(name = "at_time")
    private LocalTime time;

    @Column(name = "patient_id")
    private Long patientId;

    @Column(name = "full_name", length = 200)
    private String fullName;

    @Column(name = "phone", length = 11)
    private String phone;

    @Column(name = "note", updatable = false, length = 300)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AppointmentStatus status = AppointmentStatus.BOOKED;

    @Column(name = "booked_by", nullable = false, updatable = false)
    private Long bookedBy;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_by", nullable = false)
    private Long updatedBy;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    /** One more with every change: a caller who read an older one is refused. */
    @Column(name = "version", nullable = false)
    private int version;

    protected Appointment() {
    }

    private Appointment(String note, long by) {
        this.note = note;
        this.bookedBy = by;
        changed(by);
    }

    static Appointment forFile(long patientId, String note, long by) {
        Appointment appointment = new Appointment(note, by);
        appointment.patientId = patientId;
        return appointment;
    }

    static Appointment forName(String fullName, String phone, String note, long by) {
        Appointment appointment = new Appointment(note, by);
        appointment.fullName = fullName;
        appointment.phone = phone;
        return appointment;
    }

    /** Its place in a doctor's day. */
    void place(long doctorId, LocalDate day, int number) {
        this.doctorId = doctorId;
        this.day = day;
        this.number = number;
    }

    void at(LocalTime time) {
        this.time = time;
    }

    /** The patient's file takes the place of the name and mobile typed before it existed, or of a wrong file. */
    void nameFile(long patientId) {
        this.patientId = patientId;
        this.fullName = null;
        this.phone = null;
    }

    void become(AppointmentStatus status, long by) {
        this.status = status;
        changed(by);
    }

    private void changed(long by) {
        this.updatedBy = by;
        this.updatedAt = OffsetDateTime.now();
        this.version++;
    }

    public Long getId() {
        return id;
    }

    public Long getDoctorId() {
        return doctorId;
    }

    public LocalDate getDay() {
        return day;
    }

    public int getNumber() {
        return number;
    }

    public LocalTime getTime() {
        return time;
    }

    public Long getPatientId() {
        return patientId;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public String getNote() {
        return note;
    }

    public AppointmentStatus getStatus() {
        return status;
    }

    public int getVersion() {
        return version;
    }

    /** Ids only: who is booked never reaches a log. */
    @Override
    public String toString() {
        return "Appointment[id=" + id + ", status=" + status + "]";
    }
}
