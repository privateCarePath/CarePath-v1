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

/** Money received or paid back, with a receipt number. Never edited; a mistake is voided by finance. */
@Entity
@Table(name = "payments")
public class Payment extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "receipt_no", nullable = false, length = 20)
    private String receiptNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private PaymentType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PaymentMethod method;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(length = 100)
    private String reference;

    @Column(length = 300)
    private String note;

    @Column(name = "received_by", nullable = false)
    private UUID receivedBy;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by")
    private UUID voidedBy;

    @Column(name = "void_reason", length = 300)
    private String voidReason;

    @Version
    private long version;

    protected Payment() {
    }

    public Payment(UUID hospitalId, UUID admissionId, String receiptNo, PaymentType type, PaymentMethod method, BigDecimal amount,
                   String reference, String note, UUID receivedBy, String requestKey) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.receiptNo = receiptNo;
        this.type = type;
        this.method = method;
        this.amount = Money.of(amount);
        this.reference = reference;
        this.note = note;
        this.receivedBy = receivedBy;
        this.receivedAt = Instant.now();
        this.requestKey = requestKey;
    }

    public void voidBy(UUID by, Instant now, String reason) {
        if (voidedAt != null) {
            throw new ConflictException("PAYMENT_VOIDED", "الإيصال ده اتلغى قبل كده.");
        }
        voidedAt = now;
        voidedBy = by;
        voidReason = reason;
    }

    public boolean isVoided() {
        return voidedAt != null;
    }

    /** Signed effect on what the patient has paid: refunds count negative. */
    public BigDecimal signedAmount() {
        return type == PaymentType.REFUND ? amount.negate() : amount;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public String getReceiptNo() { return receiptNo; }
    public PaymentType getType() { return type; }
    public PaymentMethod getMethod() { return method; }
    public BigDecimal getAmount() { return amount; }
    public String getReference() { return reference; }
    public String getNote() { return note; }
    public UUID getReceivedBy() { return receivedBy; }
    public Instant getReceivedAt() { return receivedAt; }
    public String getVoidReason() { return voidReason; }
}
