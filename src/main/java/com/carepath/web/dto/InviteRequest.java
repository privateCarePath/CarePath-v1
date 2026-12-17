package com.carepath.web.dto;

import java.util.List;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.carepath.domain.StaffType;
import com.carepath.web.validation.NoRepeats;

/**
 * A clinic admin invites one staff member with one or more roles (an owner who
 * is also the doctor, a nurse who also books). Each role becomes its own PENDING
 * grant; accepting the invite activates them all.
 */
public record InviteRequest(
        @NotBlank(message = "full_name is required") @Size(max = 200) String fullName,
        @NotBlank(message = "email is required") @Email @Size(max = 255) String email,
        @NotEmpty(message = "staff_types needs at least one role")
        @Size(max = 4, message = "staff_types has at most 4 roles")
        @NoRepeats(message = "staff_types must not repeat a role")
        List<@NotNull StaffType> staffTypes,
        @Size(max = 100) String specialty) {

    @Override
    public String toString() {
        return "InviteRequest[staffTypes=" + staffTypes + ", fullName=[REDACTED], email=[REDACTED]]";
    }
}
