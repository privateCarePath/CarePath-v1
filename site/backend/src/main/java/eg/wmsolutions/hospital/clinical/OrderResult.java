package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** One measured value. Name, unit and range are copied from the catalog so later catalog edits never change old results. */
@Entity
@Table(name = "order_results")
public class OrderResult extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "result_value", nullable = false, length = 100)
    private String value;

    @Column(length = 30)
    private String unit;

    @Column(name = "ref_low", precision = 12, scale = 3)
    private BigDecimal refLow;

    @Column(name = "ref_high", precision = 12, scale = 3)
    private BigDecimal refHigh;

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private ResultFlag flag;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected OrderResult() {
    }

    public OrderResult(UUID hospitalId, UUID orderId, ServiceParameter p, String value, ResultFlag flag) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.orderId = orderId;
        this.name = p.getName();
        this.value = value;
        this.unit = p.getUnit();
        this.refLow = p.getRefLow();
        this.refHigh = p.getRefHigh();
        this.flag = flag;
        this.sortOrder = p.getSortOrder();
    }

    public UUID getOrderId() { return orderId; }
    public String getName() { return name; }
    public String getValue() { return value; }
    public String getUnit() { return unit; }
    public BigDecimal getRefLow() { return refLow; }
    public BigDecimal getRefHigh() { return refHigh; }
    public ResultFlag getFlag() { return flag; }
    public int getSortOrder() { return sortOrder; }
}
