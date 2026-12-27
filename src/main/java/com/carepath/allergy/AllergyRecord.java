package com.carepath.allergy;

import com.carepath.allergy.AllergyPicture.Shape;

/** An entry with what ended it, null while nothing did. */
public record AllergyRecord(AllergyEntry entry, AllergyEntryEnd end) {

    static final Shape<AllergyRecord> SHAPE = new Shape<>(r -> r.entry().getId(), r -> r.entry().getKind(),
            AllergyRecord::ending);

    private AllergyEnding ending() {
        if (end == null) {
            return null;
        }
        return end.getReplacedBy() == null ? AllergyEnding.REMOVED : AllergyEnding.CORRECTED;
    }
}
