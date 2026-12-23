package com.carepath.portal;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A person's one portal account (POR-1). Created at a clinic desk without email or
 * password, by {@code PatientAccountRepository.insertIfAbsent}; the patient adds both
 * from a setup link. Not tenant-scoped: it belongs to the person.
 */
@Entity
@Table(name = "patient_account")
public class PatientAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false, updatable = false)
    private Long personId;

    @Column(name = "email")
    private String email;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PatientAccountStatus status;

    @Column(name = "activated_at")
    private OffsetDateTime activatedAt;

    protected PatientAccount() {
    }

    /** Sets the email (already lower-cased) and password; the first time also activates the account. */
    public void completeSetup(String normalizedEmail, String newPasswordHash, OffsetDateTime now) {
        this.email = normalizedEmail;
        this.passwordHash = newPasswordHash;
        this.status = PatientAccountStatus.ACTIVE;
        if (this.activatedAt == null) {
            this.activatedAt = now;
        }
    }

    public boolean isActive() {
        return status == PatientAccountStatus.ACTIVE;
    }

    public Long getId() {
        return id;
    }

    public Long getPersonId() {
        return personId;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public PatientAccountStatus getStatus() {
        return status;
    }

    @Override
    public String toString() {
        return "PatientAccount[id=" + id + ", status=" + status + "]";
    }
}
