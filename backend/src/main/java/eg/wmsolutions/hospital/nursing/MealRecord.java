package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "meal_records")
public class MealRecord extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "meal_date", nullable = false)
    private LocalDate mealDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Meal meal;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private MealStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "diet_type", nullable = false, length = 16)
    private DietType dietType;

    @Column(length = 300)
    private String note;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected MealRecord() {
    }

    public MealRecord(UUID hospitalId, UUID admissionId, LocalDate mealDate, Meal meal, MealStatus status, DietType dietType, String note,
                      UUID recordedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.mealDate = mealDate;
        this.meal = meal;
        this.status = status;
        this.dietType = dietType;
        this.note = note;
        this.recordedBy = recordedBy;
        this.recordedAt = Instant.now();
    }

    public UUID getAdmissionId() { return admissionId; }
    public Meal getMeal() { return meal; }
    public MealStatus getStatus() { return status; }
    public String getNote() { return note; }
    public UUID getRecordedBy() { return recordedBy; }
    public Instant getRecordedAt() { return recordedAt; }
}
