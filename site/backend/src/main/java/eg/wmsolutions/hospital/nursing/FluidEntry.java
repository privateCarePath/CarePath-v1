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

/** One intake or output, in ml. The fluid balance is the sum over the 08:00-08:00 day. */
@Entity
@Table(name = "fluid_entries")
public class FluidEntry extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private FluidDirection direction;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private FluidKind kind;

    @Column(name = "amount_ml", nullable = false)
    private int amountMl;

    @Column(name = "measured_at", nullable = false)
    private Instant measuredAt;

    @Column(length = 300)
    private String note;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    protected FluidEntry() {
    }

    public FluidEntry(UUID hospitalId, UUID admissionId, FluidDirection direction, FluidKind kind, int amountMl, Instant measuredAt,
                      String note, UUID recordedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.direction = direction;
        this.kind = kind;
        this.amountMl = amountMl;
        this.measuredAt = measuredAt;
        this.note = note;
        this.recordedBy = recordedBy;
    }

    public UUID getId() { return id; }
    public FluidDirection getDirection() { return direction; }
    public FluidKind getKind() { return kind; }
    public int getAmountMl() { return amountMl; }
    public Instant getMeasuredAt() { return measuredAt; }
    public String getNote() { return note; }
    public UUID getRecordedBy() { return recordedBy; }
}
