package com.carepath.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.carepath.domain.StaffType;

/** A clinic admin invites one staff member. Legacy {@code role} becomes {@code staff_type} (D12). */
public record InviteRequest(
        @NotBlank(message = "full_name is required") @Size(max = 200) String fullName,
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotNull(message = "staff_type is required") StaffType staffType,
        @Size(max = 100) String specialty) {

    @Override
    public String toString() {
        return "InviteRequest[staffType=" + staffType + ", fullName=[REDACTED], email=[REDACTED]]";
    }
}
