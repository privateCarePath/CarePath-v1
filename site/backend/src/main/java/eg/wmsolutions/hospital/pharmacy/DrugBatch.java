package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Stock arrives in batches with an expiry date; units leave the earliest-expiring batch first. */
@Entity
@Table(name = "drug_batches")
public class DrugBatch extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "drug_id", nullable = false)
    private UUID drugId;

    @Column(name = "batch_no", nullable = false, length = 40)
    private String batchNo;

    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "received_qty", nullable = false)
    private int receivedQty;

    @Column(length = 120)
    private String supplier;

    @Column(name = "received_by", nullable = false)
    private UUID receivedBy;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Version
    private long version;

    protected DrugBatch() {
    }

    public DrugBatch(UUID hospitalId, UUID drugId, String batchNo, LocalDate expiryDate, int quantity, String supplier, UUID receivedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.drugId = drugId;
        this.batchNo = batchNo;
        this.expiryDate = expiryDate;
        this.quantity = quantity;
        this.receivedQty = quantity;
        this.supplier = supplier;
        this.receivedBy = receivedBy;
        this.receivedAt = Instant.now();
    }

    public void take(int n) {
        if (n > quantity) {
            throw new IllegalStateException("batch " + id + " has " + quantity);
        }
        quantity -= n;
    }

    public void putBack(int n) {
        quantity += n;
    }

    public void setQuantity(int q) {
        quantity = q;
    }

    public UUID getId() { return id; }
    public UUID getDrugId() { return drugId; }
    public String getBatchNo() { return batchNo; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public int getQuantity() { return quantity; }
    public int getReceivedQty() { return receivedQty; }
    public String getSupplier() { return supplier; }
    public Instant getReceivedAt() { return receivedAt; }
}
