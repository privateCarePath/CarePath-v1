package com.carepath.allergy;

/** Why an earlier entry no longer counts. */
public enum AllergyEnding {
    CORRECTED,
    REMOVED,
    /** A "none known" that nobody removed, but an allergy or a newer answer took its place (ALG-6). */
    OUTDATED
}
