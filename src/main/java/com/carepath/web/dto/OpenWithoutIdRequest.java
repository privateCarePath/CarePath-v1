package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import com.carepath.web.validation.NoLongNumber;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/patients/without-id}: whatever is known about someone with no ID, which may be
 * nothing. {@code description} tells two unknown patients apart until the ID is added.
 */
public record OpenWithoutIdRequest(
        @Size(min = 2, max = 200) @NoLongNumber
        String fullName,
        @Pattern(regexp = "01[0125][0-9]{8}", message = "Must be an Egyptian mobile number")
        String phone,
        @Pattern(regexp = "M|F", message = "Must be M or F")
        String gender,
        @Size(max = 200) @NoLongNumber
        String description,
        boolean acknowledgeDuplicateWarning) {

    public OpenWithoutIdRequest {
        fullName = PatientInput.text(fullName);
        phone = PatientInput.number(phone);
        gender = PatientInput.text(gender);
        description = PatientInput.text(description);
    }

    @Override
    public String toString() {
        return "OpenWithoutIdRequest[redacted]";
    }
}
