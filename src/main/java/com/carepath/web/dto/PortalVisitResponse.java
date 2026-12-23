package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A visit as the patient reads it, its corrections oldest first. The list leaves {@code notes} out
 * and says {@code has_notes}; the visit's own page carries them. {@code correctionReason} is there
 * only when the visit corrects one that was voided. No staff, patient or visibility fields.
 */
public record PortalVisitResponse(long id, String clinic, String doctorName, String doctorSpecialty,
                                  String departmentName, OffsetDateTime visitDatetime, String diagnosis,
                                  boolean hasNotes, String notes, String correctionReason, OffsetDateTime createdAt,
                                  List<PortalCorrection> corrections) {

    @Override
    public String toString() {
        return "PortalVisitResponse[id=" + id + "]";
    }
}
