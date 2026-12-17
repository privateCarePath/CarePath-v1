package com.carepath.patient;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * A person registered as a patient at one clinic (ID-R9): one row per person per
 * clinic, numbered by the clinic's own running {@code fileNo}.
 *
 * <p>A national-ID patient is identified through {@code personId}; the number itself
 * is never stored, only the person's HMAC fingerprint. Birth date, sex and birth
 * governorate come from that number and never change (ID-R3). A passport patient
 * keeps the passport number and has none of the three. {@code normalizedFullName} is
 * the Arabic-normalised match key search and the duplicate warning compare
 * ({@link ArabicNameNormalizer}); {@code fullName} is what is shown.
 */
@Entity
@Table(name = "patient")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class Patient extends TenantScopedEntity {

    public static final String NATIONAL_ID = "NATIONAL_ID";
    public static final String PASSPORT = "PASSPORT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false, updatable = false)
    private Long personId;

    @Column(name = "file_no", nullable = false, updatable = false)
    private Long fileNo;

    @Column(name = "identifier_type", nullable = false, updatable = false, length = 20)
    private String identifierType;

    @Column(name = "passport_number", updatable = false, length = 20)
    private String passportNumber;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Column(name = "normalized_full_name", nullable = false, length = 200)
    private String normalizedFullName;

    @Column(name = "birth_date", updatable = false)
    private LocalDate birthDate;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "gender", updatable = false, length = 1)
    private String gender;

    @Column(name = "birth_governorate", updatable = false, length = 50)
    private String birthGovernorate;

    @Column(name = "phone", nullable = false, length = 11)
    private String phone;

    @Column(name = "address")
    private String address;

    @Column(name = "governorate", length = 50)
    private String governorate;

    @Column(name = "occupation", length = 100)
    private String occupation;

    @Column(name = "marital_status", length = 20)
    private String maritalStatus;

    @Column(name = "emergency_contact_name", length = 200)
    private String emergencyContactName;

    @Column(name = "emergency_contact_phone", length = 20)
    private String emergencyContactPhone;

    @Column(name = "emergency_contact_relation", length = 50)
    private String emergencyContactRelation;

    @Column(name = "blood_type", length = 3)
    private String bloodType;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Patient() {
    }

    static Patient byNationalId(Long personId, Long fileNo, LocalDate birthDate, String gender,
                                String birthGovernorate) {
        Patient patient = new Patient();
        patient.personId = personId;
        patient.fileNo = fileNo;
        patient.identifierType = NATIONAL_ID;
        patient.birthDate = birthDate;
        patient.gender = gender;
        patient.birthGovernorate = birthGovernorate;
        return patient;
    }

    static Patient byPassport(Long personId, Long fileNo, String passportNumber) {
        Patient patient = new Patient();
        patient.personId = personId;
        patient.fileNo = fileNo;
        patient.identifierType = PASSPORT;
        patient.passportNumber = passportNumber;
        return patient;
    }

    /** Sets the shown name and its match key together, so they cannot drift apart. */
    void rename(String fullName, String normalizedFullName) {
        this.fullName = fullName;
        this.normalizedFullName = normalizedFullName;
    }

    public Long getId() {
        return id;
    }

    public Long getPersonId() {
        return personId;
    }

    public Long getFileNo() {
        return fileNo;
    }

    public String getIdentifierType() {
        return identifierType;
    }

    public String getPassportNumber() {
        return passportNumber;
    }

    public String getFullName() {
        return fullName;
    }

    public String getNormalizedFullName() {
        return normalizedFullName;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public String getGender() {
        return gender;
    }

    public String getBirthGovernorate() {
        return birthGovernorate;
    }

    public String getPhone() {
        return phone;
    }

    void setPhone(String phone) {
        this.phone = phone;
    }

    public String getAddress() {
        return address;
    }

    void setAddress(String address) {
        this.address = address;
    }

    public String getGovernorate() {
        return governorate;
    }

    void setGovernorate(String governorate) {
        this.governorate = governorate;
    }

    public String getOccupation() {
        return occupation;
    }

    void setOccupation(String occupation) {
        this.occupation = occupation;
    }

    public String getMaritalStatus() {
        return maritalStatus;
    }

    void setMaritalStatus(String maritalStatus) {
        this.maritalStatus = maritalStatus;
    }

    public String getEmergencyContactName() {
        return emergencyContactName;
    }

    void setEmergencyContactName(String emergencyContactName) {
        this.emergencyContactName = emergencyContactName;
    }

    public String getEmergencyContactPhone() {
        return emergencyContactPhone;
    }

    void setEmergencyContactPhone(String emergencyContactPhone) {
        this.emergencyContactPhone = emergencyContactPhone;
    }

    public String getEmergencyContactRelation() {
        return emergencyContactRelation;
    }

    void setEmergencyContactRelation(String emergencyContactRelation) {
        this.emergencyContactRelation = emergencyContactRelation;
    }

    public String getBloodType() {
        return bloodType;
    }

    void setBloodType(String bloodType) {
        this.bloodType = bloodType;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** Ids only: a log line must never carry the name, mobile or passport number. */
    @Override
    public String toString() {
        return "Patient[id=" + id + ", fileNo=" + fileNo + ", facilityId=" + getFacilityId() + "]";
    }
}
