package eg.wmsolutions.hospital.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Egyptian pounds with two decimals, rounded half-up. Never double. */
public final class Money {
    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private Money() {
    }

    public static BigDecimal of(BigDecimal v) {
        return v == null ? ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return of(base.multiply(percent).divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP));
    }
}
