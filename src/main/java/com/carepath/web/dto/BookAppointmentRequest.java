package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;

import com.carepath.patient.PatientInput;
import com.carepath.web.validation.NoLongNumber;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/appointments}: a doctor and a day, and either a patient's file or, for someone who
 * phones and has none, a name and a mobile. Cleaned on arrival, as for a registration.
 */
public record BookAppointmentRequest(
        @NotNull Long doctorId,
        @NotNull LocalDate day,
        @JsonFormat(pattern = "HH:mm") LocalTime time,
        Long patientId,
        @Size(min = 2, max = 200) @NoLongNumber String fullName,
        @Pattern(regexp = "01[0125][0-9]{8}", message = "Must be an Egyptian mobile number") String phone,
        @Size(max = 300) @NoLongNumber String note) {

    public BookAppointmentRequest {
        fullName = PatientInput.text(fullName);
        phone = PatientInput.number(phone);
        note = PatientInput.text(note);
    }

    @AssertTrue(message = "Give a patient's file, or a name and a mobile")
    public boolean isPatientConsistent() {
        return patientId == null ? fullName != null && phone != null : fullName == null && phone == null;
    }

    @Override
    public String toString() {
        return "BookAppointmentRequest[]";
    }
}
