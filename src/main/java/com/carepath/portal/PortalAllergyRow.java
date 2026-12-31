package com.carepath.portal;

import java.time.Instant;

import com.carepath.allergy.AllergyEnding;
import com.carepath.allergy.AllergyKind;
import com.carepath.allergy.AllergyPicture;

/** One line about allergies as the portal reads it, or a linked clinic that has none: then {@code id} is null. */
public interface PortalAllergyRow {

    /** How a line ended doesn't reach the portal, only that it did. */
    AllergyPicture.Shape<PortalAllergyRow> SHAPE = new AllergyPicture.Shape<>(
            PortalAllergyRow::getId, PortalAllergyRow::getKind, row -> row.isEnded() ? AllergyEnding.REMOVED : null);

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
