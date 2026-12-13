package com.carepath.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

/**
 * One human being: the identity core every role hangs off (an {@link AppUser}
 * staff credential and one {@link StaffRole} per authority held in a clinic in
 * A1; patient records and the portal account from A4).
 *
 * <p>Deliberately <strong>not</strong> tenant-scoped. A person is not owned by a
 * facility, which is what lets the same human hold roles in several.
 *
 * <h2>Identity, not authority</h2>
 * Nothing here grants anything. What someone may do lives on {@link StaffRole},
 * and only while that row is ACTIVE.
 *
 * <h2>{@code nationalIdHash}</h2>
 * {@code HMAC-SHA256(pepper, nationalId)} from {@code NationalIdHasher} (D9).
 * Nullable: a staff member created by onboarding or invite has supplied no
 * national ID. Uniqueness is a partial index over the non-null values.
 *
 * <p>D17: this fingerprint is the only trace of the number. No column holds the
 * number itself, a reversible copy, or a masked part of it; a physical card is
 * verified by hashing what is typed and comparing.
 *
 * <p>{@link #toString()} names the row by id only. A person reaches logs by
 * accident (a debugger, an exception, a Hibernate trace), and nothing here other
 * than the id is safe to write down.
 */
@Entity
@Table(name = "person")
public class Person {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "national_id_hash", length = 64)
    private String nationalIdHash;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    /** Derived from the national ID, never supplied by a client, never updated. */
    @Column(name = "date_of_birth", updatable = false)
    private LocalDate dateOfBirth;

    /** Derived from the national ID. CHAR(1) in the schema, hence the CHAR JDBC type. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "gender", length = 1, updatable = false)
    private String gender;

    @Column(name = "phone", length = 30)
    private String phone;

    /** Lower-case (R6); the schema enforces it. */
    @Column(name = "email", length = 255)
    private String email;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNationalIdHash() {
        return nationalIdHash;
    }

    public void setNationalIdHash(String nationalIdHash) {
        this.nationalIdHash = nationalIdHash;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public void setDateOfBirth(LocalDate dateOfBirth) {
        this.dateOfBirth = dateOfBirth;
    }

    public String getGender() {
        return gender;
    }

    public void setGender(String gender) {
        this.gender = gender;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "Person[id=" + id + "]";
    }
}
