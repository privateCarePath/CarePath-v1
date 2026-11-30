package com.carepath.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.carepath.domain.FacilityType;

/**
 * D10: one call creates the facility, its first admin's person and credential, and
 * a PENDING ADMIN grant. {@link #toString()} leaves out the admin's name and email.
 */
public record OnboardFacilityRequest(
        @NotNull FacilityType type,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 500) String address,
        @Size(max = 30) String phone,
        @Size(max = 64) String timezone,
        @NotNull @Valid FirstAdmin firstAdmin) {

    public record FirstAdmin(
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Email @Size(max = 255) String email) {

        @Override
        public String toString() {
            return "FirstAdmin[redacted]";
        }
    }

    @Override
    public String toString() {
        return "OnboardFacilityRequest[type=" + type + ", firstAdmin=redacted]";
    }
}
