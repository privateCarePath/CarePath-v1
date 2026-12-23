package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import com.carepath.web.validation.NoLongNumber;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/patients/{id}/identity}: the ID of a patient whose file was opened without one,
 * with the same fields and rules as a registration ({@link RegisterPatientRequest}).
 */
public record AddIdentityRequest(
        @NotNull @Pattern(regexp = "NATIONAL_ID|PASSPORT", message = "Must be NATIONAL_ID or PASSPORT")
        String identifierType,
        String nationalId,
        @Pattern(regexp = "[A-Z0-9]{5,20}", message = "Must be 5 to 20 letters and digits")
        String passportNumber,
        @NotBlank @Size(min = 2, max = 200) @NoLongNumber
        String fullName,
        @NotBlank @Pattern(regexp = "01[0125][0-9]{8}", message = "Must be an Egyptian mobile number")
        String phone,
        Boolean adultAttested,
        boolean acknowledgeDuplicateWarning) {

    public AddIdentityRequest {
        nationalId = PatientInput.number(nationalId);
        passportNumber = PatientInput.passport(passportNumber);
        fullName = PatientInput.text(fullName);
        phone = PatientInput.number(phone);
    }

    /** A national ID comes with no passport; a passport comes with a number and no national ID. */
    @AssertTrue(message = "Give the identifier that matches the identifier type")
    public boolean isIdentifierConsistent() {
        if ("PASSPORT".equals(identifierType)) {
            return passportNumber != null && nationalId == null;
        }
        return passportNumber == null;
    }

    @Override
    public String toString() {
        return "AddIdentityRequest[identifierType=" + identifierType + ", redacted]";
    }
}
