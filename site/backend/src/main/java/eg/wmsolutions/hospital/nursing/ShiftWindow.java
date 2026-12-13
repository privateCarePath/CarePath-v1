package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.common.HospitalClock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

/** The time span of one nursing shift (or one 08:00-08:00 fluid-balance day), in UTC instants. */
public record ShiftWindow(LocalDate date, Shift shift, Instant from, Instant to) {
    static final LocalTime DAY_START = LocalTime.of(8, 0);
    static final LocalTime NIGHT_START = LocalTime.of(20, 0);

    public static ShiftWindow of(LocalDate date, Shift shift) {
        ZonedDateTime start = date.atTime(shift == Shift.DAY ? DAY_START : NIGHT_START).atZone(HospitalClock.ZONE);
        return new ShiftWindow(date, shift, start.toInstant(), start.plusHours(12).toInstant());
    }

    /** The shift running at this moment. A night shift belongs to the date it started on. */
    public static ShiftWindow current(Instant now) {
        ZonedDateTime t = now.atZone(HospitalClock.ZONE);
        LocalTime time = t.toLocalTime();
        if (!time.isBefore(DAY_START) && time.isBefore(NIGHT_START)) {
            return of(t.toLocalDate(), Shift.DAY);
        }
        return of(time.isBefore(DAY_START) ? t.toLocalDate().minusDays(1) : t.toLocalDate(), Shift.NIGHT);
    }

    /** The fluid-balance day: 08:00 on this date to 08:00 the next day. */
    public static ShiftWindow balanceDay(LocalDate date) {
        ShiftWindow day = of(date, Shift.DAY);
        return new ShiftWindow(date, Shift.DAY, day.from(), day.from().plusSeconds(24 * 3600));
    }

    public static LocalDate balanceDayOf(Instant now) {
        ZonedDateTime t = now.atZone(HospitalClock.ZONE);
        return t.toLocalTime().isBefore(DAY_START) ? t.toLocalDate().minusDays(1) : t.toLocalDate();
    }
}
