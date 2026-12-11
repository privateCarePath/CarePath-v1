package eg.wmsolutions.hospital.billing;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Discounts up to these limits are approved on request; larger ones wait for finance. */
@ConfigurationProperties(prefix = "carepath.billing")
public record BillingProperties(BigDecimal autoApproveDiscountPercent, BigDecimal autoApproveDiscountAmount) {
    public BillingProperties {
        autoApproveDiscountPercent = autoApproveDiscountPercent == null ? new BigDecimal("10") : autoApproveDiscountPercent;
        autoApproveDiscountAmount = autoApproveDiscountAmount == null ? new BigDecimal("500") : autoApproveDiscountAmount;
    }
}
