package eg.wmsolutions.hospital.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TermsTest {
    private final Terms axa = new Terms(UUID.randomUUID(), "AXA", UUID.randomUUID(), new BigDecimal("80"), new BigDecimal("10"), null,
            Set.of("SERVICE:CT_BRAIN"));

    @Test
    void cashPatientsPayEverything() {
        Terms.Split s = Terms.CASH.split(new BigDecimal("150"), ItemType.SERVICE, "CBC", false);
        assertThat(s.patient()).isEqualByComparingTo("150.00");
        assertThat(s.payer()).isEqualByComparingTo("0");
    }

    @Test
    void contractDiscountThenCoverage() {
        Terms.Split s = axa.split(new BigDecimal("150"), ItemType.SERVICE, "CBC", false);
        assertThat(s.contractDiscount()).isEqualByComparingTo("15.00");
        assertThat(s.payer()).isEqualByComparingTo("108.00");
        assertThat(s.patient()).isEqualByComparingTo("27.00");
        assertThat(s.contractDiscount().add(s.payer()).add(s.patient())).isEqualByComparingTo(s.amount());
    }

    @Test
    void excludedAndPatientOnlyItemsAreThePatients() {
        assertThat(axa.split(new BigDecimal("1200"), ItemType.SERVICE, "CT_BRAIN", false).patient()).isEqualByComparingTo("1200.00");
        assertThat(axa.split(new BigDecimal("500"), null, null, true).patient()).isEqualByComparingTo("500.00");
    }

    @Test
    void roundingKeepsTheLineBalanced() {
        Terms odd = new Terms(UUID.randomUUID(), "X", null, new BigDecimal("33.33"), new BigDecimal("7.5"), null, Set.of());
        Terms.Split s = odd.split(new BigDecimal("99.99"), ItemType.SERVICE, "CBC", false);
        assertThat(s.contractDiscount().add(s.payer()).add(s.patient())).isEqualByComparingTo("99.99");
    }
}
