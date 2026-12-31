package com.carepath.audit;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What clinic staff did, in the words the patient reads (PAL-6). The exact action stays on the server:
 * "recorded a visit" on a day without one in the portal would tell the patient that the doctor hid it.
 */
public enum PatientActivity {

    /** Registered the patient at the clinic, or opened an emergency file. */
    REGISTERED,
    /** Opened the file. */
    FILE,
    /** Changed the patient's details. */
    DETAILS,
    /** Read, recorded, corrected, withdrew or discussed a visit. */
    VISITS,
    /** Read, added, corrected or removed an allergy. */
    ALLERGIES,
    /** Booked an appointment or changed it. */
    APPOINTMENTS,
    /** Linked an emergency file to the patient's, or undid it. */
    FILES_LINKED,
    /** Gave the patient portal access, or removed it. */
    PORTAL_ACCESS,
    /** Read what the patient had shared with them from other clinics. */
    SHARED_RECORD;

    private static final Set<String> SHOWN = Arrays.stream(AuditAction.values())
            .filter(action -> of(action).isPresent())
            .map(Enum::name)
            .collect(Collectors.toUnmodifiableSet());

    /**
     * The group of an action, or empty for one the patient's log leaves out: searches, which show many
     * patients at once, and what the patient did. No default, so a new action has to be given its place.
     */
    public static Optional<PatientActivity> of(AuditAction action) {
        return Optional.ofNullable(switch (action) {
            case REGISTER_PATIENT -> REGISTERED;
            case VIEW_PROFILE -> FILE;
            case UPDATE_PATIENT, PATIENT_ID_ADDED -> DETAILS;
            case VIEW_VISIT_HISTORY, CREATE_VISIT, AMEND_VISIT, VOID_VISIT, DISPUTE_LIST_VIEWED,
                 CLINIC_ANSWERED_DISPUTE -> VISITS;
            case VIEW_ALLERGIES, UPDATE_ALLERGIES -> ALLERGIES;
            case CHANGE_APPOINTMENT -> APPOINTMENTS;
            case PATIENT_FILES_LINKED, PATIENT_FILES_UNLINKED -> FILES_LINKED;
            case LINK_PATIENT_ACCOUNT, UNLINK_PATIENT_ACCOUNT -> PORTAL_ACCESS;
            case VIEW_SHARED_RECORD -> SHARED_RECORD;
            case SEARCH_RESULT_SHOWN, PORTAL_VIEW_HISTORY, PORTAL_EXPORT_HISTORY, PORTAL_VIEW_VISIT,
                 PORTAL_VIEW_ALLERGIES, PATIENT_REVIEW_CONFIRMED, PATIENT_REVIEW_DISPUTED -> null;
        });
    }

    /** The names of the actions that have a group, as {@code access_log} stores them. */
    public static Set<String> shownActions() {
        return SHOWN;
    }
}
