package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import com.carepath.web.validation.NoLongNumber;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * {@code PATCH /api/v1/patients/{id}}: a field left out (null) stays as it is; a
 * blank one clears it, where it may be empty. The name and the mobile can change but
 * not be cleared. The identifier fields are accepted only to be compared: sending
 * the patient's own value is fine, a different one is {@code IMMUTABLE_FIELD}.
 * The sex and the description change only on a file without an ID ({@code IMMUTABLE_FIELD}
 * otherwise). Birth date and governorate of birth are not fields here (unknown field, 400).
 */
public record UpdatePatientRequest(
        @Size(min = 2, max = 200) @NoLongNumber
        String fullName,
        @Pattern(regexp = "01[0125][0-9]{8}", message = "Must be an Egyptian mobile number")
        String phone,
        @Size(max = 500)
        String address,
        @Size(max = 50)
        String governorate,
        @Size(max = 100)
        String occupation,
        @Pattern(regexp = "|SINGLE|MARRIED|DIVORCED|WIDOWED", message = "Not a marital status")
        String maritalStatus,
        @Size(max = 200) @NoLongNumber
        String emergencyContactName,
        @Pattern(regexp = "|\\+?[0-9]{7,15}", message = "Must be a phone number")
        String emergencyContactPhone,
        @Size(max = 50)
        String emergencyContactRelation,
        @Pattern(regexp = "|A\\+|A-|B\\+|B-|AB\\+|AB-|O\\+|O-", message = "Not a blood type")
        String bloodType,
        @Pattern(regexp = "|M|F", message = "Must be M or F")
        String gender,
        @Size(max = 200) @NoLongNumber
        String description,
        String identifierType,
        String passportNumber,
        String nationalId) {

    public UpdatePatientRequest {
        fullName = PatientInput.textOrBlank(fullName);
        phone = PatientInput.numberOrBlank(phone);
        address = PatientInput.textOrBlank(address);
        governorate = PatientInput.textOrBlank(governorate);
        occupation = PatientInput.textOrBlank(occupation);
        maritalStatus = PatientInput.textOrBlank(maritalStatus);
        emergencyContactName = PatientInput.textOrBlank(emergencyContactName);
        emergencyContactPhone = PatientInput.numberOrBlank(emergencyContactPhone);
        emergencyContactRelation = PatientInput.textOrBlank(emergencyContactRelation);
        bloodType = PatientInput.textOrBlank(bloodType);
        gender = PatientInput.textOrBlank(gender);
        description = PatientInput.textOrBlank(description);
        passportNumber = PatientInput.passport(passportNumber);
        nationalId = PatientInput.number(nationalId);
    }

    @Override
    public String toString() {
        return "UpdatePatientRequest[redacted]";
    }
}
