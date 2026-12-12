package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.clinical.FrequencyCode;

/** Units suggested for a day's supply, assuming one unit per dose; the ward can change the number before sending. */
public final class DailyUnits {
    private DailyUnits() {
    }

    public static int of(FrequencyCode f) {
        return switch (f) {
            case Q4H -> 6;
            case Q6H -> 4;
            case Q8H -> 3;
            case Q12H -> 2;
            case Q24H, ONCE -> 1;
            case PRN -> 2;
        };
    }
}
