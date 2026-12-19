package com.carepath.web.dto;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/patients/{patientId}/visits}.
 *
 * <p>Notably absent: the doctor, department, specialty and clinic. The doctor is
 * the caller, the department comes from the doctor's record, the specialty is
 * snapshotted from the doctor's grant, and the clinic is the bound tenant. A
 * missing {@code visit_datetime} means now; a missing {@code patient_visible}
 * means visible. It is set once, here: visits are append-only.
 */
public record RecordVisitRequest(
        OffsetDateTime visitDatetime,
        @Size(max = 2000) String diagnosis,
        @Size(max = 10000) String notes,
        Boolean patientVisible) {

    @Override
    public String toString() {
        return "RecordVisitRequest[visitDatetime=" + visitDatetime + "]";
    }
}
