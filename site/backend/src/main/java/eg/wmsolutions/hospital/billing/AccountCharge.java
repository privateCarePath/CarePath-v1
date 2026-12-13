package eg.wmsolutions.hospital.billing;

import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One line on the patient's bill. The price is copied at charge time; a wrong line is voided, never edited. */
@Entity
@Table(name = "account_charges")
public class AccountCharge extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private ChargeKind kind;

    @Column(name = "source_id")
    private UUID sourceId;

    @Column(name = "item_type", length = 10)
    private String itemType;

    @Column(name = "item_key", length = 32)
    private String itemKey;

    @Column(nullable = false, length = 200)
    private String description;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "contract_discount", nullable = false, precision = 12, scale = 2)
    private BigDecimal contractDiscount;

    @Column(name = "payer_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal payerAmount;

    @Column(name = "patient_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal patientAmount;

    @Column(name = "charged_at", nullable = false)
    private Instant chargedAt;

    @Column(name = "charged_by")
    private UUID chargedBy;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by")
    private UUID voidedBy;

    @Column(name = "void_reason", length = 300)
    private String voidReason;

    @Version
    private long version;

    protected AccountCharge() {
    }

    public AccountCharge(UUID hospitalId, UUID admissionId, ChargeKind kind, UUID sourceId, String itemType, String itemKey, String description,
                         int quantity, BigDecimal unitPrice, eg.wmsolutions.hospital.pricing.Terms.Split split, UUID chargedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.kind = kind;
        this.sourceId = sourceId;
        this.description = description;
        this.quantity = quantity;
        this.unitPrice = Money.of(unitPrice);
        this.amount = Money.of(unitPrice.multiply(BigDecimal.valueOf(quantity)));
        this.itemType = itemType;
        this.itemKey = itemKey;
        this.contractDiscount = split.contractDiscount();
        this.payerAmount = split.payer();
        this.patientAmount = split.patient();
        this.chargedAt = Instant.now();
        this.chargedBy = chargedBy;
    }

    public void voidBy(UUID by, Instant now, String reason) {
        if (voidedAt != null) {
            throw new ConflictException("CHARGE_VOIDED", "البند ده اتلغى قبل كده.");
        }
        voidedAt = now;
        voidedBy = by;
        voidReason = reason;
    }

    public boolean isVoided() {
        return voidedAt != null;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public ChargeKind getKind() { return kind; }
    public String getDescription() { return description; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getContractDiscount() { return contractDiscount; }
    public String getItemType() { return itemType; }
    public String getItemKey() { return itemKey; }
    public BigDecimal getPayerAmount() { return payerAmount; }
    public BigDecimal getPatientAmount() { return patientAmount; }
    public Instant getChargedAt() { return chargedAt; }
    public UUID getChargedBy() { return chargedBy; }
    public String getVoidReason() { return voidReason; }
}
