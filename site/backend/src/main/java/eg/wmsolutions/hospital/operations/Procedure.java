package eg.wmsolutions.hospital.operations;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** A surgery the hospital performs. Its price lives in the price lists (item type SURGERY); this one is the starting price. */
@Entity
@Table(name = "procedures")
public class Procedure extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 32)
    private String code;

    @Column(name = "name_ar", nullable = false, length = 150)
    private String nameAr;

    @Column(name = "default_minutes", nullable = false)
    private int defaultMinutes;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected Procedure() {
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getNameAr() { return nameAr; }
    public int getDefaultMinutes() { return defaultMinutes; }
    public boolean isActive() { return active; }
}
