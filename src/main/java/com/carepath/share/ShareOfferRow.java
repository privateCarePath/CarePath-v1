package com.carepath.share;

/** Who asks, as the patient reads it. There is a row only while the code works for the account that opened it. */
public interface ShareOfferRow {

    Long getRequestId();

    String getDoctorName();

    String getDoctorSpecialty();

    String getClinic();
}
