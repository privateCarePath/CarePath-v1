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
import org.hibernate.annotations.DynamicUpdate;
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
 *
 * <p>A file without an ID ({@link #NONE}) names no person, and may lack everything but its
 * number. {@code mainPatientId} links it to the patient's own file at the clinic.
 *
 * <p>{@link DynamicUpdate}: an edit writes only the columns it changed, so one that was
 * loaded before an ID was added can't write the old identity back.
 */
@Entity
@DynamicUpdate
@Table(name = "patient")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class Patient extends TenantScopedEntity {

    public static final String NATIONAL_ID = "NATIONAL_ID";
    public static final String PASSPORT = "PASSPORT";
    public static final String NONE = "NONE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id")
    private Long personId;

    @Column(name = "file_no", nullable = false, updatable = false)
    private Long fileNo;

    @Column(name = "identifier_type", nullable = false, length = 20)
    private String identifierType;

    @Column(name = "passport_number", length = 20)
    private String passportNumber;

    @Column(name = "full_name", length = 200)
    private String fullName;

    @Column(name = "normalized_full_name", length = 200)
    private String normalizedFullName;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "gender", length = 1)
    private String gender;

    @Column(name = "birth_governorate", length = 50)
    private String birthGovernorate;

    @Column(name = "phone", length = 11)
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

    @Column(name = "description", length = 200)
    private String description;

    @Column(name = "main_patient_id")
    private Long mainPatientId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Patient() {
    }

    /** A file for someone whose ID isn't known. The sex is what staff saw, not decoded from anything. */
    static Patient withoutId(Long fileNo, String gender, String description) {
        Patient patient = new Patient();
        patient.fileNo = fileNo;
        patient.identifierType = NONE;
        patient.gender = gender;
        patient.description = description;
        return patient;
    }

    /**
     * Gives the file its ID and person. A national ID also tells the birth date, sex and governorate of
     * birth; a passport tells none, so a sex that staff typed stays. The description only told unknown
     * patients apart, so it goes.
     */
    void identify(PatientIdentities.Checked id, long person) {
        personId = person;
        description = null;
        if (id.nationalId() == null) {
            identifierType = PASSPORT;
            passportNumber = id.passportNumber();
            return;
        }
        identifierType = NATIONAL_ID;
        birthDate = id.nationalId().dateOfBirth();
        gender = id.nationalId().gender();
        birthGovernorate = id.nationalId().governorateCode();
    }

    public boolean isWithoutId() {
        return NONE.equals(identifierType);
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

    void setGender(String gender) {
        this.gender = gender;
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

    public String getDescription() {
        return description;
    }

    void setDescription(String description) {
        this.description = description;
    }

    public Long getMainPatientId() {
        return mainPatientId;
    }

    /** Null undoes the link. */
    void linkTo(Long main) {
        mainPatientId = main;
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
