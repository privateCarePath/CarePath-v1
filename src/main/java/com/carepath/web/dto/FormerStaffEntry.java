package com.carepath.web.dto;

import java.util.List;

import com.carepath.domain.StaffType;

/** Someone who worked at the clinic, with the roles taken from them (STP-10). */
public record FormerStaffEntry(long personId, String fullName, String email, List<StaffType> roles) {

    @Override
    public String toString() {
        return "FormerStaffEntry[personId=" + personId + ", roles=" + roles + ", fullName=[REDACTED], email=[REDACTED]]";
    }
}
