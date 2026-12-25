package com.carepath.licence;

import java.time.Instant;

/** One line of the operator's list as it is read. */
public interface LicenceRow {

    Long getId();

    String getFullName();

    Long getClinicId();

    String getClinicName();

    String getSpecialty();

    String getSyndicate();

    String getNumber();

    Instant getSentAt();
}
