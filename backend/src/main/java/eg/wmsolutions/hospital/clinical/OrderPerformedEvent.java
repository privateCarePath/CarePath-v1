package eg.wmsolutions.hospital.clinical;

import java.util.UUID;

/** Published when the lab or radiology receives the sample or the patient: the moment an order becomes billable. */
public record OrderPerformedEvent(UUID hospitalId, UUID orderId, UUID admissionId, UUID serviceId, UUID performedBy) {
}
