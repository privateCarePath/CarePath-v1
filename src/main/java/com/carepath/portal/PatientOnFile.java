package com.carepath.portal;

import java.time.LocalDate;

/** The patient as the newest linked clinic registered them. */
public interface PatientOnFile {

    String getFullName();

    LocalDate getBirthDate();
}
