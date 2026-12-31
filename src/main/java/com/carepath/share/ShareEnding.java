package com.carepath.share;

/** Why a share is over, as the patient reads it. */
public enum ShareEnding {
    /** Its time ran out. */
    EXPIRED,
    /** The patient stopped it. */
    STOPPED,
    /** The patient agreed to a newer one with the same doctor. */
    REPLACED,
    /** The doctor, their clinic or the patient's password changed. The patient isn't told which. */
    CLOSED
}
