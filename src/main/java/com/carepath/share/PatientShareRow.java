package com.carepath.share;

import java.time.Instant;

/** One share as the patient reads it, open or over. */
public interface PatientShareRow {

    Long getId();

    String getDoctorName();

    String getDoctorSpecialty();

    String getClinic();

    Instant getAgreedAt();

    Instant getExpiresAt();

    /** Whether the doctor can read it now: the very condition their reading has. */
    boolean isOpen();

    boolean isExpired();

    /** STOPPED or REPLACED, or null when nobody ended it. */
    ShareEnding getEndReason();

    Instant getEndedAt();
}
