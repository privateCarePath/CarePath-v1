package eg.wmsolutions.hospital.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import eg.wmsolutions.hospital.clinical.FrequencyCode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FefoTest {
    private final UUID soon = UUID.randomUUID();
    private final UUID later = UUID.randomUUID();

    @Test
    void takesTheEarliestExpiryFirst() {
        List<Fefo.Take> t = Fefo.allocate(List.of(new Fefo.Lot(soon, 3), new Fefo.Lot(later, 10)), 5);
        assertThat(t).containsExactly(new Fefo.Take(soon, 3), new Fefo.Take(later, 2));
    }

    @Test
    void refusesMoreThanThereIs() {
        assertThat(Fefo.allocate(List.of(new Fefo.Lot(soon, 3)), 4)).isNull();
        assertThat(Fefo.allocate(List.of(new Fefo.Lot(soon, 3)), 3)).containsExactly(new Fefo.Take(soon, 3));
    }

    @Test
    void aDaysSupplyFollowsTheFrequency() {
        assertThat(DailyUnits.of(FrequencyCode.Q8H)).isEqualTo(3);
        assertThat(DailyUnits.of(FrequencyCode.Q4H)).isEqualTo(6);
        assertThat(DailyUnits.of(FrequencyCode.Q24H)).isEqualTo(1);
    }
}
