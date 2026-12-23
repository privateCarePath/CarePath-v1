package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import com.carepath.web.validation.NoLongNumber;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/patients}. Inputs are cleaned on arrival (Arabic digits to
 * ASCII, spaces and dashes out of numbers, the passport upper-cased, the name's
 * spacing collapsed), so validation and the service see the canonical form.
 * The national ID is checked and decoded by the service ({@code NATIONAL_ID_INVALID}).
 * Birth date, sex and governorate are not fields: an attempt to send them is an
 * unknown field (400), because the server derives them from the ID.
 */
public record RegisterPatientRequest(
        @NotNull @Pattern(regexp = "NATIONAL_ID|PASSPORT", message = "Must be NATIONAL_ID or PASSPORT")
        String identifierType,
        String nationalId,
        @Pattern(regexp = "[A-Z0-9]{5,20}", message = "Must be 5 to 20 letters and digits")
        String passportNumber,
        @NotBlank @Size(min = 2, max = 200) @NoLongNumber
        String fullName,
        @NotBlank @Pattern(regexp = "01[0125][0-9]{8}", message = "Must be an Egyptian mobile number")
        String phone,
        @Size(max = 500)
        String address,
        @Size(max = 50)
        String governorate,
        Boolean adultAttested,
        boolean acknowledgeDuplicateWarning) {

    public RegisterPatientRequest {
        nationalId = PatientInput.number(nationalId);
        passportNumber = PatientInput.passport(passportNumber);
        fullName = PatientInput.text(fullName);
        phone = PatientInput.number(phone);
        address = PatientInput.text(address);
        governorate = PatientInput.text(governorate);
    }

    /** A national-ID registration carries no passport; a passport registration carries a passport and no ID. */
    @AssertTrue(message = "Give the identifier that matches the identifier type")
    public boolean isIdentifierConsistent() {
        if ("PASSPORT".equals(identifierType)) {
            return passportNumber != null && nationalId == null;
        }
        return passportNumber == null;
    }

    @Override
    public String toString() {
        return "RegisterPatientRequest[identifierType=" + identifierType
                + ", acknowledgeDuplicateWarning=" + acknowledgeDuplicateWarning + ", identifiers redacted]";
    }
}
