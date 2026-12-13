package eg.wmsolutions.hospital.pharmacy;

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

/** Units the ward sends back. Stock and the bill change only when the pharmacy receives them. */
@Entity
@Table(name = "drug_returns")
public class DrugReturn extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "line_id", nullable = false)
    private UUID lineId;

    @Column(nullable = false)
    private int quantity;

    @Column(length = 300)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ReturnStatus status;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "received_by")
    private UUID receivedBy;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Version
    private long version;

    protected DrugReturn() {
    }

    public DrugReturn(UUID hospitalId, UUID lineId, int quantity, String reason, UUID requestedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.lineId = lineId;
        this.quantity = quantity;
        this.reason = reason;
        this.status = ReturnStatus.PENDING;
        this.requestedBy = requestedBy;
        this.requestedAt = Instant.now();
    }

    public void receive(UUID by, Instant now) {
        if (status != ReturnStatus.PENDING) {
            throw new ConflictException("RETURN_RECEIVED", "المرتجع ده اتستلم قبل كده.");
        }
        status = ReturnStatus.RECEIVED;
        receivedBy = by;
        receivedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getLineId() { return lineId; }
    public int getQuantity() { return quantity; }
    public String getReason() { return reason; }
    public ReturnStatus getStatus() { return status; }
    public UUID getRequestedBy() { return requestedBy; }
    public Instant getRequestedAt() { return requestedAt; }
}
