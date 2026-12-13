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
import java.time.Instant;
import java.util.UUID;

/**
 * A full snapshot of a list's prices, effective from {@code validFrom} once approved. Versions are never edited:
 * a change is a new version, so a bill always shows the price that applied when the item was charged.
 */
@Entity
@Table(name = "price_list_versions")
public class PriceListVersion extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "price_list_id", nullable = false)
    private UUID priceListId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private VersionStatus status;

    @Column(length = 300)
    private String note;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Version
    private long version;

    protected PriceListVersion() {
    }

    public PriceListVersion(UUID hospitalId, UUID priceListId, int versionNo, Instant validFrom, String note, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.priceListId = priceListId;
        this.versionNo = versionNo;
        this.validFrom = validFrom;
        this.status = VersionStatus.PENDING;
        this.note = note;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    /** Approving never makes prices retroactive: a start date already past becomes the moment of approval. */
    public void decide(boolean approve, UUID by, Instant now) {
        if (status != VersionStatus.PENDING) {
            throw new ConflictException("VERSION_DECIDED", "النسخة دي اتاخد فيها قرار قبل كده.");
        }
        status = approve ? VersionStatus.ACTIVE : VersionStatus.REJECTED;
        if (approve && validFrom.isBefore(now)) {
            validFrom = now;
        }
        decidedBy = by;
        decidedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getPriceListId() { return priceListId; }
    public int getVersionNo() { return versionNo; }
    public Instant getValidFrom() { return validFrom; }
    public VersionStatus getStatus() { return status; }
    public String getNote() { return note; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getDecidedBy() { return decidedBy; }
}
