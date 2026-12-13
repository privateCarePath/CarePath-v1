package eg.wmsolutions.hospital.pricing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An agreement with an insurer or company: which price list, what they cover, the contract discount and an optional
 * cap per admission. Changing terms affects only items charged afterwards.
 */
@Entity
@Table(name = "contracts")
public class Contract extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 150)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "payer_kind", nullable = false, length = 12)
    private PayerKind payerKind;

    @Column(name = "price_list_id", nullable = false)
    private UUID priceListId;

    @Column(name = "coverage_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal coveragePercent;

    @Column(name = "discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(name = "max_per_admission", precision = 12, scale = 2)
    private BigDecimal maxPerAdmission;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private LocalDate validTo;

    @Column(nullable = false)
    private boolean active;

    @Column(length = 500)
    private String note;

    @Version
    private long version;

    protected Contract() {
    }

    public Contract(UUID hospitalId, String name) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.name = name;
    }

    public void setTerms(String name, PayerKind kind, UUID priceListId, BigDecimal coverage, BigDecimal discount, BigDecimal cap,
                         LocalDate from, LocalDate to, boolean active, String note) {
        this.name = name;
        this.payerKind = kind;
        this.priceListId = priceListId;
        this.coveragePercent = coverage;
        this.discountPercent = discount;
        this.maxPerAdmission = cap;
        this.validFrom = from;
        this.validTo = to;
        this.active = active;
        this.note = note;
    }

    /** Usable for a new admission on this date. */
    public boolean isUsableOn(LocalDate day) {
        return active && !day.isBefore(validFrom) && (validTo == null || !day.isAfter(validTo));
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public PayerKind getPayerKind() { return payerKind; }
    public UUID getPriceListId() { return priceListId; }
    public BigDecimal getCoveragePercent() { return coveragePercent; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
    public BigDecimal getMaxPerAdmission() { return maxPerAdmission; }
    public LocalDate getValidFrom() { return validFrom; }
    public LocalDate getValidTo() { return validTo; }
    public boolean isActive() { return active; }
    public String getNote() { return note; }
}
