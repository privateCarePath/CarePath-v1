package eg.wmsolutions.hospital.common;

import java.time.ZoneId;

public final class HospitalClock {
    /** Hospital-facing dates (admission numbers, reports) use Cairo time; storage is always UTC. */
    public static final ZoneId ZONE = ZoneId.of("Africa/Cairo");

    private HospitalClock() {
    }
}
