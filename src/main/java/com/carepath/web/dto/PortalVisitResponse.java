package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A visit as the patient reads it, its corrections oldest first. The list leaves {@code notes} out
 * and says {@code has_notes}; the visit's own page carries them. {@code correctionReason} is there
 * only when the visit corrects one that was voided. {@code review} is null until the patient reviews
 * this version. A {@code withdrawn} entry was reported and then voided, and has no diagnosis, notes or
 * reason; {@code versionOnly} says that another version of that visit still stands. No staff ids, patient
 * or visibility fields.
 */
public record PortalVisitResponse(long id, String clinic, String doctorName, String doctorSpecialty,
                                  String departmentName, OffsetDateTime visitDatetime, String diagnosis,
                                  boolean hasNotes, String notes, String correctionReason, OffsetDateTime createdAt,
                                  List<PortalCorrection> corrections, PortalReview review, boolean withdrawn,
                                  boolean versionOnly) {

    @Override
    public String toString() {
        return "PortalVisitResponse[id=" + id + "]";
    }
}
