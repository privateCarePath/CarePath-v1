package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A void, as returned to the admin who made it. Carries no clinical field: an
 * admin has no clinical read (SEC-R5). {@code liveCorrectionIds} names the
 * corrections of this visit that are still in the file (VIS-R8 keeps them), by id
 * only, so the admin can void them too.
 */
public record VoidedVisitResponse(
        long visitId,
        long patientId,
        String reason,
        long voidedBy,
        OffsetDateTime voidedAt,
        List<Long> liveCorrectionIds) {

    @Override
    public String toString() {
        return "VoidedVisitResponse[visitId=" + visitId + "]";
    }
}
