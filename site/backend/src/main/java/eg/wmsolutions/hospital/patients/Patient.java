package eg.wmsolutions.hospital.patients;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "patients")
public class Patient extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 20)
    private String mrn;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Column(name = "national_id", length = 14)
    private String nationalId;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private Gender gender;

    @Column(length = 20)
    private String phone;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by")
    private UUID createdBy;

    @Version
    private long version;

    protected Patient() {
    }

    public Patient(UUID hospitalId, String mrn, String fullName, String nationalId, LocalDate birthDate, Gender gender,
                   String phone, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.mrn = mrn;
        this.fullName = fullName;
        this.nationalId = nationalId;
        this.birthDate = birthDate;
        this.gender = gender;
        this.phone = phone;
        this.createdAt = Instant.now();
        this.createdBy = createdBy;
    }

    public UUID getId() { return id; }
    public String getMrn() { return mrn; }
    public String getFullName() { return fullName; }
    public String getNationalId() { return nationalId; }
    public LocalDate getBirthDate() { return birthDate; }
    public Gender getGender() { return gender; }
    public String getPhone() { return phone; }
}
