package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** A measured value of a test (Hb, WBC...) with its unit and adult reference range. */
@Entity
@Table(name = "service_parameters")
public class ServiceParameter extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 30)
    private String unit;

    @Column(name = "ref_low", precision = 12, scale = 3)
    private BigDecimal refLow;

    @Column(name = "ref_high", precision = 12, scale = 3)
    private BigDecimal refHigh;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected ServiceParameter() {
    }

    public UUID getId() { return id; }
    public UUID getServiceId() { return serviceId; }
    public String getName() { return name; }
    public String getUnit() { return unit; }
    public BigDecimal getRefLow() { return refLow; }
    public BigDecimal getRefHigh() { return refHigh; }
    public int getSortOrder() { return sortOrder; }
}
