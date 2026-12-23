package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** A correction of a visit, as nested under the visit in a history listing. */
public record Amendment(
        long id,
        long doctorId,
        String doctorName,
        String doctorSpecialty,
        Long departmentId,
        String departmentName,
        OffsetDateTime visitDatetime,
        String diagnosis,
        String notes,
        String amendmentReason,
        OffsetDateTime createdAt,
        VisitReviewView review,
        VisitVoidView voided) {

    @Override
    public String toString() {
        return "Amendment[id=" + id + "]";
    }
}
