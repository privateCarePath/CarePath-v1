package eg.wmsolutions.hospital.pricing;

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

/** What a payer owes for one discharged admission. Finance records what was actually received. */
@Entity
@Table(name = "contract_claims")
public class ContractClaim extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "contract_id", nullable = false)
    private UUID contractId;

    @Column(name = "admission_id", nullable = false, unique = true)
    private UUID admissionId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private ClaimStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "settled_amount", precision = 12, scale = 2)
    private BigDecimal settledAmount;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "settled_by")
    private UUID settledBy;

    @Column(length = 100)
    private String reference;

    @Version
    private long version;

    protected ContractClaim() {
    }

    public ContractClaim(UUID hospitalId, UUID contractId, UUID admissionId, BigDecimal amount) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.contractId = contractId;
        this.admissionId = admissionId;
        this.amount = amount;
        this.status = ClaimStatus.OPEN;
        this.createdAt = Instant.now();
    }

    public void settle(BigDecimal received, String ref, UUID by, Instant now) {
        if (status != ClaimStatus.OPEN) {
            throw new ConflictException("CLAIM_SETTLED", "المطالبة دي اتقفلت قبل كده.");
        }
        status = ClaimStatus.SETTLED;
        settledAmount = received;
        reference = ref;
        settledBy = by;
        settledAt = now;
    }

    public UUID getId() { return id; }
    public UUID getContractId() { return contractId; }
    public UUID getAdmissionId() { return admissionId; }
    public BigDecimal getAmount() { return amount; }
    public ClaimStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public BigDecimal getSettledAmount() { return settledAmount; }
    public Instant getSettledAt() { return settledAt; }
    public UUID getSettledBy() { return settledBy; }
    public String getReference() { return reference; }
}
