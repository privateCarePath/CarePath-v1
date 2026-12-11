package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** The current diet is the newest order; older ones stay as history. */
@Entity
@Table(name = "diet_orders")
public class DietOrder extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "diet_type", nullable = false, length = 16)
    private DietType dietType;

    @Column(length = 300)
    private String note;

    @Column(name = "ordered_by", nullable = false)
    private UUID orderedBy;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    protected DietOrder() {
    }

    public DietOrder(UUID hospitalId, UUID admissionId, DietType dietType, String note, UUID orderedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.dietType = dietType;
        this.note = note;
        this.orderedBy = orderedBy;
        this.orderedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public DietType getDietType() { return dietType; }
    public String getNote() { return note; }
    public UUID getOrderedBy() { return orderedBy; }
    public Instant getOrderedAt() { return orderedAt; }
}
