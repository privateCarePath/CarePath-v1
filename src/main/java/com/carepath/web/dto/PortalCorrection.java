package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** A correction under the visit it corrects, as the patient reads it. {@code notes} only on the visit's own page. */
public record PortalCorrection(long id, String doctorName, String doctorSpecialty, String diagnosis, boolean hasNotes,
                               String notes, String reason, OffsetDateTime createdAt, PortalReview review) {

    @Override
    public String toString() {
        return "PortalCorrection[id=" + id + "]";
    }
}
