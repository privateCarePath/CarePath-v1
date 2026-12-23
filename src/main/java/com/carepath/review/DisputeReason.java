package com.carepath.review;

/** Why a patient reported a visit. Stored by name in {@code visit_review.dispute_reason}. */
public enum DisputeReason {
    I_DID_NOT_ATTEND,
    ATTENDED_BUT_CONTENT_WRONG,
    NOT_THIS_DOCTOR,
    /** Needs the patient's own words. */
    OTHER
}
