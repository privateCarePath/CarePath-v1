package eg.wmsolutions.hospital.discharge;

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

/** The doctor's decision that the patient can leave, with the discharge summary. One per admission; rewriting replaces it. */
@Entity
@Table(name = "discharge_orders")
public class DischargeOrder extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false, unique = true)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "discharge_type", nullable = false, length = 16)
    private DischargeType dischargeType;

    @Column(nullable = false, length = 4000)
    private String summary;

    @Column(name = "follow_up", length = 1000)
    private String followUp;

    @Column(name = "ordered_by", nullable = false)
    private UUID orderedBy;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    @Column(name = "discharged_by")
    private UUID dischargedBy;

    @Column(name = "discharged_at")
    private Instant dischargedAt;

    @Version
    private long version;

    protected DischargeOrder() {
    }

    public DischargeOrder(UUID hospitalId, UUID admissionId) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
    }

    public void write(DischargeType type, String summary, String followUp, UUID by, Instant now) {
        this.dischargeType = type;
        this.summary = summary;
        this.followUp = followUp;
        this.orderedBy = by;
        this.orderedAt = now;
    }

    public void completed(UUID by, Instant now) {
        this.dischargedBy = by;
        this.dischargedAt = now;
    }

    public UUID getAdmissionId() { return admissionId; }
    public DischargeType getDischargeType() { return dischargeType; }
    public String getSummary() { return summary; }
    public String getFollowUp() { return followUp; }
    public UUID getOrderedBy() { return orderedBy; }
    public Instant getOrderedAt() { return orderedAt; }
    public UUID getDischargedBy() { return dischargedBy; }
    public Instant getDischargedAt() { return dischargedAt; }
}
