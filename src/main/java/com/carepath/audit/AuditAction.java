package com.carepath.audit;

/**
 * What an {@code access_log} row records. Stored by name, so a constant is never
 * renamed or removed once rows carry it; new actions arrive with the features
 * that perform them (visits, the portal, documents).
 */
public enum AuditAction {

    /** A patient was registered at the clinic. */
    REGISTER_PATIENT,

    /** A patient's details were changed. */
    UPDATE_PATIENT,

    /** A patient's file was opened. */
    VIEW_PROFILE,

    /** A patient appeared in a search or lookup result (one row per patient shown). */
    SEARCH_RESULT_SHOWN
}
