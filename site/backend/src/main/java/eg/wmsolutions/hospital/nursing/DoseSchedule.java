package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.clinical.FrequencyCode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Dose times are computed, not stored: the first dose is due at the hour the drug was prescribed
 * (prescribed 10:20 → first dose 10:00, i.e. now), then every N hours, until the course ends or the drug is stopped.
 * Only what the nurse records (given / not given) is stored.
 */
public final class DoseSchedule {
    /** A dose can be recorded from an hour before its time; after an hour past its time it is overdue. */
    public static final Duration WINDOW = Duration.ofMinutes(60);

    private DoseSchedule() {
    }

    public record Plan(Instant prescribedAt, FrequencyCode frequency, Integer durationDays, Instant stoppedAt) {
        Instant anchor() {
            return prescribedAt.truncatedTo(ChronoUnit.HOURS);
        }

        Instant end() {
            Instant byDuration = durationDays == null ? null : anchor().plus(Duration.ofDays(durationDays));
            if (stoppedAt == null) {
                return byDuration;
            }
            return byDuration == null || stoppedAt.isBefore(byDuration) ? stoppedAt : byDuration;
        }
    }

    public static List<Instant> times(Plan p, Instant from, Instant to) {
        List<Instant> out = new ArrayList<>();
        if (p.frequency() == FrequencyCode.PRN) {
            return out;
        }
        Instant anchor = p.anchor();
        Instant end = p.end();
        if (p.frequency() == FrequencyCode.ONCE) {
            if (!anchor.isBefore(from) && anchor.isBefore(to) && (end == null || anchor.isBefore(end))) {
                out.add(anchor);
            }
            return out;
        }
        long step = p.frequency().hours() * 3600L;
        long k = Math.max(0, Math.floorDiv(Duration.between(anchor, from).getSeconds() + step - 1, step));
        for (Instant t = anchor.plusSeconds(k * step); t.isBefore(to); t = t.plusSeconds(step)) {
            if (end != null && !t.isBefore(end)) {
                break;
            }
            out.add(t);
        }
        return out;
    }

    public static boolean isScheduled(Plan p, Instant t) {
        return times(p, t, t.plusSeconds(1)).contains(t);
    }
}
