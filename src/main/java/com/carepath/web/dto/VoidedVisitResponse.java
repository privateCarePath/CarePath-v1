package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * A void, as returned to the admin who made it. Carries no clinical field: an
 * admin has no clinical read (SEC-R5).
 */
public record VoidedVisitResponse(
        long visitId,
        long patientId,
        String reason,
        long voidedBy,
        OffsetDateTime voidedAt) {

    @Override
    public String toString() {
        return "VoidedVisitResponse[visitId=" + visitId + "]";
    }
}
