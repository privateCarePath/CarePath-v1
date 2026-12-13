package eg.wmsolutions.hospital.billing;

import static org.assertj.core.api.Assertions.assertThat;

import eg.wmsolutions.hospital.common.HospitalClock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class BedNightsTest {
    private static List<BedNights.Line> lines(String in, String out, BedNights.Segment... segs) {
        return BedNights.lines(Instant.parse(in), Instant.parse(out), List.of(segs), HospitalClock.ZONE);
    }

    private static BedNights.Segment seg(String from, String cls) {
        return new BedNights.Segment(Instant.parse(from), cls);
    }

    @Test
    void sameDayStayIsOneNight() {
        assertThat(lines("2026-12-10T07:00:00Z", "2026-12-10T15:00:00Z", seg("2026-12-10T07:00:00Z", "FIRST")))
                .containsExactly(new BedNights.Line("FIRST", 1, java.time.LocalDate.of(2026, 12, 10)));
    }

    @Test
    void countsDateChangesInCairoTime() {
        // 23:30 Cairo on the 10th to 09:00 Cairo on the 13th: nights of the 10th, 11th and 12th.
        List<BedNights.Line> l = lines("2026-12-10T21:30:00Z", "2026-12-13T07:00:00Z", seg("2026-12-10T21:30:00Z", "SECOND"));
        assertThat(l).hasSize(1);
        assertThat(l.get(0).nights()).isEqualTo(3);
    }

    @Test
    void eachNightIsChargedAtTheBedHeldAtMidnight() {
        // Admitted on the 10th in SECOND, moved to ICU at 15:00 Cairo on the 11th, back to SECOND on the 12th at 10:00 Cairo.
        List<BedNights.Line> l = lines("2026-12-10T08:00:00Z", "2026-12-14T08:00:00Z",
                seg("2026-12-10T08:00:00Z", "SECOND"), seg("2026-12-11T13:00:00Z", "ICU"), seg("2026-12-12T08:00:00Z", "SECOND"));
        assertThat(l).extracting(BedNights.Line::bedClass, BedNights.Line::nights)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("SECOND", 1), org.assertj.core.groups.Tuple.tuple("ICU", 1),
                        org.assertj.core.groups.Tuple.tuple("SECOND", 2));
    }
}
