package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** One orderable test or procedure in a hospital's catalog (CBC, chest X-ray, ECG...). Prices come in M5. */
@Entity
@Table(name = "services")
public class ServiceItem extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 32)
    private String code;

    @Column(name = "name_ar", nullable = false, length = 200)
    private String nameAr;

    @Column(name = "name_en", length = 200)
    private String nameEn;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ServiceCategory category;

    @Column(length = 50)
    private String specimen;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    /** Cash price in EGP (placeholder until M5 price lists). */
    @Column(nullable = false, precision = 12, scale = 2)
    private java.math.BigDecimal price;

    protected ServiceItem() {
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getNameAr() { return nameAr; }
    public String getNameEn() { return nameEn; }
    public ServiceCategory getCategory() { return category; }
    public String getSpecimen() { return specimen; }
    public boolean isActive() { return active; }
    public int getSortOrder() { return sortOrder; }
    public java.math.BigDecimal getPrice() { return price; }
}
