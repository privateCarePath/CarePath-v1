package eg.wmsolutions.hospital.pricing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A named set of prices. Each hospital has one cash list; contracts can point to their own lists. */
@Entity
@Table(name = "price_lists")
public class PriceList extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "is_cash", nullable = false)
    private boolean cash;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PriceList() {
    }

    public PriceList(UUID hospitalId, String name, boolean cash) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.name = name;
        this.cash = cash;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public boolean isCash() { return cash; }
    public boolean isActive() { return active; }
}
