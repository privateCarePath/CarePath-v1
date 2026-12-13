package eg.wmsolutions.hospital.adt;

import java.time.Instant;
import java.util.UUID;

/** Who is in a bed right now, for the bed board. */
public record Occupant(UUID bedId, UUID admissionId, String patientName, String patientMrn, Instant admittedAt) {
}
