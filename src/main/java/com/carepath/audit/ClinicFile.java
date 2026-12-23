package com.carepath.audit;

/** One patient file: the clinic it belongs to, the patient row and the person behind it. */
public record ClinicFile(long facilityId, long patientId, long personId) {
}
