package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** A formulary item, counted in units (vial, ampoule, bag). Its price lives in the price lists (item type DRUG). */
@Entity
@Table(name = "drugs")
public class Drug extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 32)
    private String code;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 40)
    private String form;

    @Column(nullable = false, length = 40)
    private String strength;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(name = "reorder_level", nullable = false)
    private int reorderLevel;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected Drug() {
    }

    public String label() {
        return name + " " + strength;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getForm() { return form; }
    public String getStrength() { return strength; }
    public int getReorderLevel() { return reorderLevel; }
    public boolean isActive() { return active; }
}
