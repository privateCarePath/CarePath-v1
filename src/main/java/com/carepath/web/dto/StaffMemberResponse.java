package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.domain.StaffType;
import com.carepath.licence.LicenceStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One staff member of the caller's clinic (STP-3, STP-4). {@code self} says it is the caller's own page.
 * The visits are those this person recorded here: a number and a date, nothing about a patient.
 * {@code licenceStatus} is there for a doctor only, and never the number or the operator's reason.
 */
public record StaffMemberResponse(long personId,
                                  String fullName,
                                  String email,
                                  boolean self,
                                  List<Role> roles,
                                  long visitsRecorded,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) OffsetDateTime lastVisitAt,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) LicenceStatus licenceStatus) {

    /** A role held now, and since when. */
    public record Role(StaffType staffType,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String specialty,
                       OffsetDateTime joinedAt) {
    }

    @Override
    public String toString() {
        return "StaffMemberResponse[personId=" + personId + ", fullName=[REDACTED], email=[REDACTED]]";
    }
}
