package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** A medication order. Nursing gives doses against it (M3) and pharmacy dispenses it (M6). Changing a dose = stop + new. */
@Entity
@Table(name = "prescriptions")
public class Prescription extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "drug_name", nullable = false, length = 200)
    private String drugName;

    @Column(name = "drug_id")
    private UUID drugId;

    @Column(nullable = false, length = 50)
    private String dose;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DrugRoute route;

    @Enumerated(EnumType.STRING)
    @Column(name = "frequency_code", nullable = false, length = 8)
    private FrequencyCode frequencyCode;

    /** Optional free-text timing note (e.g. "بعد الأكل"); the schedule comes from frequencyCode. */
    @Column(length = 50)
    private String frequency;

    @Column(name = "duration_days")
    private Integer durationDays;

    @Column(length = 500)
    private String instructions;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PrescriptionStatus status;

    @Column(name = "prescribed_by", nullable = false)
    private UUID prescribedBy;

    @Column(name = "prescribed_at", nullable = false)
    private Instant prescribedAt;

    @Column(name = "stopped_by")
    private UUID stoppedBy;

    @Column(name = "stopped_at")
    private Instant stoppedAt;

    @Column(name = "stop_reason", length = 500)
    private String stopReason;

    @Version
    private long version;

    protected Prescription() {
    }

    public Prescription(UUID hospitalId, UUID admissionId, String drugName, String dose, DrugRoute route, FrequencyCode frequencyCode,
                        String frequency, Integer durationDays, String instructions, UUID prescribedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.drugName = drugName;
        this.dose = dose;
        this.route = route;
        this.frequencyCode = frequencyCode;
        this.frequency = frequency;
        this.durationDays = durationDays;
        this.instructions = instructions;
        this.status = PrescriptionStatus.ACTIVE;
        this.prescribedBy = prescribedBy;
        this.prescribedAt = Instant.now();
    }

    public void stop(UUID by, Instant now, String reason) {
        if (status != PrescriptionStatus.ACTIVE) {
            throw new ConflictException("PRESCRIPTION_STOPPED", "العلاج ده متوقف قبل كده.");
        }
        status = PrescriptionStatus.STOPPED;
        stoppedBy = by;
        stoppedAt = now;
        stopReason = reason;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }

    public UUID getDrugId() { return drugId; }

    /** Set when the doctor picked the medicine from the pharmacy's list; the pharmacy can then dispense it. */
    public void linkDrug(UUID drugId) {
        this.drugId = drugId;
    }
    public String getDrugName() { return drugName; }
    public String getDose() { return dose; }
    public DrugRoute getRoute() { return route; }
    public FrequencyCode getFrequencyCode() { return frequencyCode; }
    public String getFrequency() { return frequency; }
    public Integer getDurationDays() { return durationDays; }
    public String getInstructions() { return instructions; }
    public PrescriptionStatus getStatus() { return status; }
    public UUID getPrescribedBy() { return prescribedBy; }
    public Instant getPrescribedAt() { return prescribedAt; }
    public UUID getStoppedBy() { return stoppedBy; }
    public Instant getStoppedAt() { return stoppedAt; }
    public String getStopReason() { return stopReason; }
}
