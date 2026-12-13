package eg.wmsolutions.hospital.nursing;

import static org.assertj.core.api.Assertions.assertThat;

import eg.wmsolutions.hospital.clinical.FrequencyCode;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DoseScheduleTest {
    private static final Instant PRESCRIBED = Instant.parse("2026-12-10T08:20:00Z"); // 10:20 Cairo

    private static DoseSchedule.Plan plan(FrequencyCode f, Integer days, Instant stopped) {
        return new DoseSchedule.Plan(PRESCRIBED, f, days, stopped);
    }

    @Test
    void everyEightHoursFromTheHourOfPrescribing() {
        ShiftWindow day = ShiftWindow.of(LocalDate.of(2026, 12, 10), Shift.DAY); // 06:00Z - 18:00Z
        assertThat(DoseSchedule.times(plan(FrequencyCode.Q8H, null, null), day.from(), day.to()))
                .containsExactly(Instant.parse("2026-12-10T08:00:00Z"), Instant.parse("2026-12-10T16:00:00Z"));
        ShiftWindow night = ShiftWindow.of(LocalDate.of(2026, 12, 10), Shift.NIGHT); // 18:00Z - 06:00Z
        assertThat(DoseSchedule.times(plan(FrequencyCode.Q8H, null, null), night.from(), night.to()))
                .containsExactly(Instant.parse("2026-12-11T00:00:00Z"));
    }

    @Test
    void courseEndsAfterItsDaysAndWhenStopped() {
        Instant from = Instant.parse("2026-12-10T00:00:00Z");
        Instant to = Instant.parse("2026-12-20T00:00:00Z");
        assertThat(DoseSchedule.times(plan(FrequencyCode.Q12H, 2, null), from, to)).hasSize(4);
        assertThat(DoseSchedule.times(plan(FrequencyCode.Q12H, null, Instant.parse("2026-12-11T09:00:00Z")), from, to))
                .containsExactly(Instant.parse("2026-12-10T08:00:00Z"), Instant.parse("2026-12-10T20:00:00Z"), Instant.parse("2026-12-11T08:00:00Z"));
    }

    @Test
    void onceAndPrn() {
        Instant from = Instant.parse("2026-12-10T00:00:00Z");
        Instant to = Instant.parse("2026-12-12T00:00:00Z");
        assertThat(DoseSchedule.times(plan(FrequencyCode.ONCE, null, null), from, to)).containsExactly(Instant.parse("2026-12-10T08:00:00Z"));
        assertThat(DoseSchedule.times(plan(FrequencyCode.PRN, null, null), from, to)).isEmpty();
    }

    @Test
    void onlyRealDoseTimesAreScheduled() {
        DoseSchedule.Plan p = plan(FrequencyCode.Q6H, null, null);
        assertThat(DoseSchedule.isScheduled(p, Instant.parse("2026-12-10T14:00:00Z"))).isTrue();
        assertThat(DoseSchedule.isScheduled(p, Instant.parse("2026-12-10T15:00:00Z"))).isFalse();
        assertThat(DoseSchedule.isScheduled(p, Instant.parse("2026-12-10T02:00:00Z"))).isFalse();
    }

    @Test
    void currentShiftAroundMidnightBelongsToTheNightThatStartedTheDayBefore() {
        ShiftWindow w = ShiftWindow.current(Instant.parse("2026-12-10T23:30:00Z")); // 01:30 Cairo on the 11th
        assertThat(w.shift()).isEqualTo(Shift.NIGHT);
        assertThat(w.date()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(w.from()).isEqualTo(Instant.parse("2026-12-10T18:00:00Z")); // 20:00 Cairo on the 10th
        ShiftWindow early = ShiftWindow.current(Instant.parse("2026-12-11T03:00:00Z")); // 05:00 Cairo on the 11th
        assertThat(early.date()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(ShiftWindow.current(Instant.parse("2026-12-11T07:00:00Z")).shift()).isEqualTo(Shift.DAY); // 09:00 Cairo
    }
}
