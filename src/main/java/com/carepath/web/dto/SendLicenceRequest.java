package com.carepath.web.dto;

import com.carepath.licence.Syndicate;
import com.carepath.patient.PatientInput;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The syndicate and registration number a doctor sends for checking (LIC-7). The number has 3 to 12 letters
 * or digits besides spaces and dashes, so a national ID is refused before it reaches anything that stores.
 */
public record SendLicenceRequest(
        @NotNull Syndicate syndicate,
        @NotBlank @Size(max = 40)
        @Pattern(regexp = "^(?:[ -]*[0-9A-Za-z]){3,12}[ -]*$", message = "number must have 3 to 12 letters or digits")
        String number) {

    /** Kept as typed, trimmed, with its digits in ASCII. */
    public SendLicenceRequest {
        number = number == null ? null : PatientInput.westernDigits(number).trim();
    }

    @Override
    public String toString() {
        return "SendLicenceRequest[syndicate=" + syndicate + ", number=[REDACTED]]";
    }
}
