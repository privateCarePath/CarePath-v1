package eg.wmsolutions.hospital.clinical;

/** ORDERED → COLLECTED (sample or patient received) → RESULTED (entered, waiting approval) → FINAL (approved, visible to doctors). */
public enum OrderStatus {
    ORDERED, COLLECTED, RESULTED, FINAL, CANCELLED
}
