package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A visit as returned by the API: on a write, the row just inserted; in a history
 * listing, a top-level visit with its corrections nested in {@code amendments},
 * oldest first.
 *
 * <p>Visits are append-only. There is no PUT, PATCH or DELETE on a visit: a
 * correction is a new row from {@code POST /api/v1/visits/{id}/amend}, carrying
 * {@code amends_visit_id} and {@code amendment_reason}. {@code doctor_specialty}
 * is the snapshot taken when the row was written, not the doctor's current one.
 * {@code review} is the patient's, and {@code voided} is set only on a reported
 * version that was voided; both are absent when there is none. {@code from_file} is set only
 * on a visit that shows in this patient's history because a doctor linked the file it is in.
 */
public record VisitResponse(
        long id,
        long patientId,
        long doctorId,
        String doctorName,
        String doctorSpecialty,
        Long departmentId,
        String departmentName,
        OffsetDateTime visitDatetime,
        String diagnosis,
        String notes,
        Long amendsVisitId,
        String amendmentReason,
        boolean patientVisible,
        OffsetDateTime createdAt,
        List<Amendment> amendments,
        VisitReviewView review,
        VisitVoidView voided,
        PatientFileRef fromFile) {

    @Override
    public String toString() {
        return "VisitResponse[id=" + id + ", patientId=" + patientId + "]";
    }
}
