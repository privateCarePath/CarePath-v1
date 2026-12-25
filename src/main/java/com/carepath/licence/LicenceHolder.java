package com.carepath.licence;

/** Who sent a request, from where. {@code specialty} is that of their latest doctor role there. */
public interface LicenceHolder {

    String getFullName();

    String getEmail();

    String getSpecialty();

    Long getClinicId();

    String getClinicName();

    String getClinicPhone();

    String getClinicStatus();
}
