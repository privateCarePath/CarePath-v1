package com.carepath.allergy;

/** What a file says about allergies: the server's answer, so no screen reads one out of an empty list. */
public enum AllergyState {
    LISTED,
    NONE_KNOWN,
    /** Nobody wrote anything that still stands. It never means "none". */
    NOT_RECORDED
}
