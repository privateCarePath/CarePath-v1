package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "dispense_lines")
public class DispenseLine extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "prescription_id", nullable = false)
    private UUID prescriptionId;

    @Column(name = "drug_id", nullable = false)
    private UUID drugId;

    @Column(name = "requested_qty", nullable = false)
    private int requestedQty;

    @Column(name = "dispensed_qty", nullable = false)
    private int dispensedQty;

    @Column(name = "returned_qty", nullable = false)
    private int returnedQty;

    @Column(name = "charge_id")
    private UUID chargeId;

    protected DispenseLine() {
    }

    public DispenseLine(UUID hospitalId, UUID requestId, UUID prescriptionId, UUID drugId, int requestedQty) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.requestId = requestId;
        this.prescriptionId = prescriptionId;
        this.drugId = drugId;
        this.requestedQty = requestedQty;
    }

    public void dispensed(int qty, UUID chargeId) {
        this.dispensedQty = qty;
        this.chargeId = chargeId;
    }

    public void returned(int qty, UUID newChargeId) {
        this.returnedQty += qty;
        this.chargeId = newChargeId;
    }

    public UUID getId() { return id; }
    public UUID getRequestId() { return requestId; }
    public UUID getPrescriptionId() { return prescriptionId; }
    public UUID getDrugId() { return drugId; }
    public int getRequestedQty() { return requestedQty; }
    public int getDispensedQty() { return dispensedQty; }
    public int getReturnedQty() { return returnedQty; }
    public UUID getChargeId() { return chargeId; }
}
