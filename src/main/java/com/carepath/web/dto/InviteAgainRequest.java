package com.carepath.web.dto;

import java.util.List;

import com.carepath.domain.StaffType;
import com.carepath.web.validation.NoRepeats;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The roles a former staff member comes back with. Their name and email are the login's (STP-10). */
public record InviteAgainRequest(
        @NotEmpty(message = "staff_types needs at least one role")
        @Size(max = 4, message = "staff_types has at most 4 roles")
        @NoRepeats(message = "staff_types must not repeat a role")
        List<@NotNull StaffType> staffTypes,
        @Size(max = 100) String specialty) {
}
