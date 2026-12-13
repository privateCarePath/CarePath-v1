package eg.wmsolutions.hospital.pricing;

import eg.wmsolutions.hospital.billing.Money;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

/**
 * Who pays what for an item. CASH terms: the patient pays the cash price. Contract terms: the contract discount comes off
 * the list price, the payer covers its percentage of the rest, the patient pays the remainder; excluded items are the
 * patient's in full. The per-admission cap is applied on the whole bill (see BillingService).
 */
public record Terms(UUID contractId, String contractName, UUID priceListId, BigDecimal coveragePercent, BigDecimal discountPercent,
                    BigDecimal maxPerAdmission, Set<String> exclusions) {

    public record Split(BigDecimal amount, BigDecimal contractDiscount, BigDecimal payer, BigDecimal patient) {
    }

    public static final Terms CASH = new Terms(null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, Set.of());

    public boolean isContract() {
        return contractId != null;
    }

    public static String key(ItemType type, String code) {
        return type + ":" + code;
    }

    public boolean excludes(ItemType type, String code) {
        return exclusions.contains(key(type, code));
    }

    public Split split(BigDecimal amount, ItemType type, String code, boolean patientOnly) {
        BigDecimal a = Money.of(amount);
        if (!isContract() || patientOnly || (type != null && excludes(type, code))) {
            return new Split(a, Money.ZERO, Money.ZERO, a);
        }
        BigDecimal discount = Money.percentOf(a, discountPercent);
        BigDecimal after = a.subtract(discount);
        BigDecimal payer = Money.percentOf(after, coveragePercent);
        return new Split(a, discount, payer, Money.of(after.subtract(payer)));
    }
}
