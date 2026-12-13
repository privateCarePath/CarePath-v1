package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** History of bed moves. Never edited: a wrong move is fixed by another move. */
@Entity
@Table(name = "bed_transfers")
public class BedTransfer extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "from_bed_id", nullable = false)
    private UUID fromBedId;

    @Column(name = "to_bed_id", nullable = false)
    private UUID toBedId;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "transferred_at", nullable = false)
    private Instant transferredAt;

    @Column(name = "transferred_by", nullable = false)
    private UUID transferredBy;

    protected BedTransfer() {
    }

    public BedTransfer(UUID hospitalId, UUID admissionId, UUID fromBedId, UUID toBedId, String reason, UUID transferredBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.fromBedId = fromBedId;
        this.toBedId = toBedId;
        this.reason = reason;
        this.transferredAt = Instant.now();
        this.transferredBy = transferredBy;
    }

    public UUID getAdmissionId() { return admissionId; }
    public UUID getFromBedId() { return fromBedId; }
    public UUID getToBedId() { return toBedId; }
    public String getReason() { return reason; }
    public Instant getTransferredAt() { return transferredAt; }
}
