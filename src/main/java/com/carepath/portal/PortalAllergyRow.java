package com.carepath.portal;

import java.time.Instant;

import com.carepath.allergy.AllergyKind;

/** One line about allergies as the portal reads it, or a linked clinic that has none: then {@code id} is null. */
public interface PortalAllergyRow {

    Long getFacilityId();

    String getClinic();

    Long getId();

    AllergyKind getKind();

    /** Null once the line was corrected or removed, and for "none known". */
    String getSubstance();

    String getReaction();

    Instant getRecordedAt();

    /** Corrected or removed. */
    boolean isEnded();
}
