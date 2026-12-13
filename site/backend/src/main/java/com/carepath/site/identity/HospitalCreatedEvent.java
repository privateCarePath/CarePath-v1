package com.carepath.site.identity;

import java.util.UUID;

/** Published inside the creation transaction, so other modules (catalog...) can seed per-hospital data. */
public record HospitalCreatedEvent(UUID hospitalId) {
}
