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
    SEARCH_RESULT_SHOWN,
    /** A visit was recorded for the patient. */
    CREATE_VISIT,
    /** The patient's visit history was read. */
    VIEW_VISIT_HISTORY,
    /** A correction of one of the patient's visits was recorded. */
    AMEND_VISIT,
    /** One of the patient's visits was voided. */
    VOID_VISIT,
    /** The patient's file was joined to their portal account, or a portal setup link was given for it. */
    LINK_PATIENT_ACCOUNT,
    /** The clinic removed the patient's portal access to its file. */
    UNLINK_PATIENT_ACCOUNT,
    /** The patient read their visit list in the portal (one row per linked file). */
    PORTAL_VIEW_HISTORY,
    /** The patient downloaded their visits as a PDF (one row per linked file). */
    PORTAL_EXPORT_HISTORY,
    /** The patient opened one of their visits in the portal. */
    PORTAL_VIEW_VISIT,
    /** The patient confirmed one of their visits in the portal. */
    PATIENT_REVIEW_CONFIRMED,
    /** The patient reported one of their visits in the portal. */
    PATIENT_REVIEW_DISPUTED,
    /** A doctor or an administrator replied to the patient's report. */
    CLINIC_ANSWERED_DISPUTE,
    /** An administrator read a list of reports with one of the patient's (one row per patient shown). */
    DISPUTE_LIST_VIEWED,
    /** The ID was added to a file that was opened without one. */
    PATIENT_ID_ADDED,
    /** A doctor linked a file without an ID to the patient's main file (one row on each). */
    PATIENT_FILES_LINKED,
    /** A doctor undid such a link (one row on each file). */
    PATIENT_FILES_UNLINKED,
    /** The patient's allergies were read (one row per file they come from). */
    VIEW_ALLERGIES,
    /** Something was added to them, corrected or removed. It doesn't say what: whoever reads the log may not know. */
    UPDATE_ALLERGIES,
    /** The patient read their allergies in the portal (one row per file). */
    PORTAL_VIEW_ALLERGIES,
    /** An appointment of the patient was booked, moved, or taken a step on. */
    CHANGE_APPOINTMENT,
    /**
     * A doctor of this clinic read what the patient shared with them from other clinics (D32). The line is on the
     * patient's file here; the other clinics have none.
     */
    VIEW_SHARED_RECORD
}
