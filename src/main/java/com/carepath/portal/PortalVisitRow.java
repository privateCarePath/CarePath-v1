package com.carepath.portal;

import java.time.Instant;

/** One visit row as the portal reads it, names joined in. Never leaves the portal package as it is. */
public interface PortalVisitRow {

    Long getId();

    Long getFacilityId();

    Long getPatientId();

    Long getPersonId();

    String getClinic();

    String getDoctorName();

    String getDoctorSpecialty();

    String getDepartmentName();

    Instant getVisitDatetime();

    String getDiagnosis();

    String getNotes();

    Long getAmendsVisitId();

    String getAmendmentReason();

    Instant getCreatedAt();

    /** Voided after the patient reported it. Such a row has no diagnosis, notes or correction reason. */
    boolean isWithdrawn();
}
