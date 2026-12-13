package eg.wmsolutions.hospital.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Bed nights, the hotel rule: one night per date change between admission and leaving (Cairo dates), at least one.
 * Each night is charged at the class of the bed the patient was in at midnight (or when leaving, for the last one).
 * Consecutive nights in the same class are grouped into one line.
 */
public final class BedNights {
    /** The patient moved to a bed of this class at this moment. */
    public record Segment(Instant from, String bedClass) {
    }

    public record Line(String bedClass, int nights, LocalDate firstNight) {
    }

    private BedNights() {
    }

    public static List<Line> lines(Instant admittedAt, Instant end, List<Segment> segments, ZoneId zone) {
        LocalDate first = admittedAt.atZone(zone).toLocalDate();
        LocalDate last = end.atZone(zone).toLocalDate();
        List<Line> out = new ArrayList<>();
        int count = Math.max(1, (int) (last.toEpochDay() - first.toEpochDay()));
        for (int i = 0; i < count; i++) {
            LocalDate night = first.plusDays(i);
            Instant midnight = night.plusDays(1).atStartOfDay(zone).toInstant();
            Instant at = midnight.isAfter(end) ? end : midnight;
            String cls = classAt(segments, at);
            if (!out.isEmpty() && out.get(out.size() - 1).bedClass().equals(cls)) {
                Line prev = out.remove(out.size() - 1);
                out.add(new Line(cls, prev.nights() + 1, prev.firstNight()));
            } else {
                out.add(new Line(cls, 1, night));
            }
        }
        return out;
    }

    static String classAt(List<Segment> segments, Instant at) {
        String cls = segments.get(0).bedClass();
        for (Segment s : segments) {
            if (!s.from().isAfter(at)) {
                cls = s.bedClass();
            }
        }
        return cls;
    }
}
