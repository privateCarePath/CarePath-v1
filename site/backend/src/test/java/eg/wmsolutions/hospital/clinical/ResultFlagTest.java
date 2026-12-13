package eg.wmsolutions.hospital.clinical;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ResultFlagTest {
    private static final BigDecimal LOW = new BigDecimal("12.0");
    private static final BigDecimal HIGH = new BigDecimal("17.5");

    @Test
    void flagsAgainstTheReferenceRange() {
        assertThat(OrderService.flag("9.1", LOW, HIGH)).isEqualTo(ResultFlag.LOW);
        assertThat(OrderService.flag("14", LOW, HIGH)).isEqualTo(ResultFlag.NORMAL);
        assertThat(OrderService.flag("18.2", LOW, HIGH)).isEqualTo(ResultFlag.HIGH);
        assertThat(OrderService.flag("12.0", LOW, HIGH)).isEqualTo(ResultFlag.NORMAL);
    }

    @Test
    void acceptsArabicDecimalSeparatorAndComma() {
        assertThat(OrderService.flag("9٫5", LOW, HIGH)).isEqualTo(ResultFlag.LOW);
        assertThat(OrderService.flag("9,5", LOW, HIGH)).isEqualTo(ResultFlag.LOW);
    }

    @Test
    void textAndMissingRangesGetNoFlag() {
        assertThat(OrderService.flag("negative", LOW, HIGH)).isNull();
        assertThat(OrderService.flag("5", null, null)).isNull();
        assertThat(OrderService.flag(null, LOW, HIGH)).isNull();
    }

    @Test
    void openEndedRanges() {
        assertThat(OrderService.flag("0.10", null, new BigDecimal("0.04"))).isEqualTo(ResultFlag.HIGH);
        assertThat(OrderService.flag("0.01", null, new BigDecimal("0.04"))).isEqualTo(ResultFlag.NORMAL);
    }
}
