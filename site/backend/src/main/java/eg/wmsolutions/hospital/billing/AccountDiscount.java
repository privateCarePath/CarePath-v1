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

/** A discount on the whole bill: a percentage of the charges or a fixed amount. Above the limit it waits for finance. */
@Entity
@Table(name = "account_discounts")
public class AccountDiscount extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private DiscountKind kind;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal value;

    @Column(nullable = false, length = 300)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private DiscountStatus status;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Version
    private long version;

    protected AccountDiscount() {
    }

    public AccountDiscount(UUID hospitalId, UUID admissionId, DiscountKind kind, BigDecimal value, String reason, boolean approved, UUID by) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.kind = kind;
        this.value = Money.of(value);
        this.reason = reason;
        this.status = approved ? DiscountStatus.APPROVED : DiscountStatus.PENDING;
        this.requestedBy = by;
        this.requestedAt = Instant.now();
        if (approved) {
            this.decidedBy = by;
            this.decidedAt = requestedAt;
        }
    }

    public void decide(boolean approve, UUID by, Instant now) {
        if (status != DiscountStatus.PENDING) {
            throw new ConflictException("DISCOUNT_DECIDED", "الخصم ده اتاخد فيه قرار قبل كده.");
        }
        status = approve ? DiscountStatus.APPROVED : DiscountStatus.REJECTED;
        decidedBy = by;
        decidedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public DiscountKind getKind() { return kind; }
    public BigDecimal getValue() { return value; }
    public String getReason() { return reason; }
    public DiscountStatus getStatus() { return status; }
    public UUID getRequestedBy() { return requestedBy; }
    public Instant getRequestedAt() { return requestedAt; }
    public UUID getDecidedBy() { return decidedBy; }
}
