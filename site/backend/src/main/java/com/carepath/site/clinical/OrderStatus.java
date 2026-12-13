package com.carepath.site.clinical;

/** ORDERED → COLLECTED (sample or patient received) → RESULTED (entered, waiting approval) → FINAL (approved, visible to doctors). */
public enum OrderStatus {
    ORDERED, COLLECTED, RESULTED, FINAL, CANCELLED
}
