package com.carepath.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.carepath.domain.FacilityType;
import com.carepath.patient.PatientInput;

/**
 * D10: one call creates the facility, its first admin's person and credential, and
 * a PENDING ADMIN grant. {@link #toString()} leaves out the admin's name and email.
 */
public record OnboardFacilityRequest(
        @NotNull FacilityType type,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 500) String address,
        @NotBlank @Pattern(regexp = "^0\\d{8,10}$", message = "phone must be 0 followed by 8 to 10 digits") String phone,
        @Size(max = 64) String timezone,
        @NotBlank @Size(max = 100) String licenseNumber,
        @NotNull @Valid FirstAdmin firstAdmin) {

    public record FirstAdmin(
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Email @Size(max = 255) String email,
            Boolean alsoDoctor,
            @Size(max = 100) String specialty) {

        /** The owner who also treats patients here gets a DOCTOR grant beside the ADMIN one. */
        public boolean isAlsoDoctor() {
            return Boolean.TRUE.equals(alsoDoctor);
        }

        @Override
        public String toString() {
            return "FirstAdmin[redacted]";
        }
    }

    /** The licence is kept as typed, trimmed, with its digits in ASCII (#3). */
    public OnboardFacilityRequest {
        licenseNumber = licenseNumber == null ? null : PatientInput.westernDigits(licenseNumber).trim();
    }

    @Override
    public String toString() {
        return "OnboardFacilityRequest[type=" + type + ", firstAdmin=redacted]";
    }
}
