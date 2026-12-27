package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.allergy.AllergyEnding;
import com.carepath.allergy.AllergyKind;
import com.carepath.allergy.AllergyState;
import com.carepath.domain.StaffType;

/**
 * What a patient's file says about allergies, linked emergency files included.
 *
 * @param state     says it in one word, so that no reader works it out from an empty list
 * @param allergies those that stand, oldest first
 * @param noneKnown who wrote that the patient knows of none; only with that state
 * @param earlier   what was corrected, removed or outdated, newest first, 100 at most
 * @param earlierTotal how many of those there are, sent or not
 */
public record AllergyListResponse(AllergyState state, List<Line> allergies, Line noneKnown, List<Earlier> earlier,
                                  int earlierTotal) {

    /** @param fromFile the emergency file it was written in; null for the patient's own */
    public record Line(long id, String substance, String reaction, String recordedBy, StaffType recordedAs,
                       OffsetDateTime recordedAt, PatientFileRef fromFile) {

        @Override
        public String toString() {
            return "Line[id=" + id + "]";
        }
    }

    /** {@code endedBy}, {@code endedAt} and {@code reason} are null for an outdated "none known": nobody ended it. */
    public record Earlier(long id, AllergyKind kind, String substance, String reaction, String recordedBy,
                          StaffType recordedAs, OffsetDateTime recordedAt, PatientFileRef fromFile,
                          AllergyEnding ending, String endedBy, OffsetDateTime endedAt, String reason) {

        @Override
        public String toString() {
            return "Earlier[id=" + id + "]";
        }
    }

    @Override
    public String toString() {
        return "AllergyListResponse[]";
    }
}
