package com.carepath.share;

import java.time.Instant;

/** One visit of another clinic, as a doctor it was shared with reads it. Its ids never leave the server. */
public interface SharedVisitRow {

    Long getId();

    Long getFacilityId();

    String getDoctorName();

    String getDoctorSpecialty();

    String getDepartmentName();

    Instant getVisitDatetime();

    String getDiagnosis();

    String getNotes();

    Long getAmendsVisitId();

    String getAmendmentReason();

    Instant getCreatedAt();
}
