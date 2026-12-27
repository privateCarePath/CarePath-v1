package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.allergy.AllergyState;

/**
 * What one linked clinic has written about the patient's allergies. No staff name, reason or earlier entry (ALG-12).
 *
 * @param state       says it in one word, so that no reader works it out from an empty list
 * @param noneKnownAt when they were asked and knew of none; only with that state
 */
public record PortalAllergiesResponse(String clinic, AllergyState state, List<Line> allergies,
                                      OffsetDateTime noneKnownAt) {

    public record Line(String substance, String reaction, OffsetDateTime recordedAt) {

        @Override
        public String toString() {
            return "Line[]";
        }
    }

    @Override
    public String toString() {
        return "PortalAllergiesResponse[]";
    }
}
