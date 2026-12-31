package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/** Which words the patient reads for each recorded action (PAL-6). */
class PatientActivityTest {

    private static final Map<AuditAction, PatientActivity> SHOWN = Map.ofEntries(
            Map.entry(AuditAction.REGISTER_PATIENT, PatientActivity.REGISTERED),
            Map.entry(AuditAction.VIEW_PROFILE, PatientActivity.FILE),
            Map.entry(AuditAction.UPDATE_PATIENT, PatientActivity.DETAILS),
            Map.entry(AuditAction.PATIENT_ID_ADDED, PatientActivity.DETAILS),
            Map.entry(AuditAction.VIEW_VISIT_HISTORY, PatientActivity.VISITS),
            Map.entry(AuditAction.CREATE_VISIT, PatientActivity.VISITS),
            Map.entry(AuditAction.AMEND_VISIT, PatientActivity.VISITS),
            Map.entry(AuditAction.VOID_VISIT, PatientActivity.VISITS),
            Map.entry(AuditAction.DISPUTE_LIST_VIEWED, PatientActivity.VISITS),
            Map.entry(AuditAction.CLINIC_ANSWERED_DISPUTE, PatientActivity.VISITS),
            Map.entry(AuditAction.VIEW_ALLERGIES, PatientActivity.ALLERGIES),
            Map.entry(AuditAction.UPDATE_ALLERGIES, PatientActivity.ALLERGIES),
            Map.entry(AuditAction.VIEW_SHARED_RECORD, PatientActivity.SHARED_RECORD),
            Map.entry(AuditAction.CHANGE_APPOINTMENT, PatientActivity.APPOINTMENTS),
            Map.entry(AuditAction.PATIENT_FILES_LINKED, PatientActivity.FILES_LINKED),
            Map.entry(AuditAction.PATIENT_FILES_UNLINKED, PatientActivity.FILES_LINKED),
            Map.entry(AuditAction.LINK_PATIENT_ACCOUNT, PatientActivity.PORTAL_ACCESS),
            Map.entry(AuditAction.UNLINK_PATIENT_ACCOUNT, PatientActivity.PORTAL_ACCESS));

    @Test
    void eachActionHasItsGroup() {
        SHOWN.forEach((action, group) -> assertThat(PatientActivity.of(action)).as(action.name()).contains(group));
    }

    @Test
    void searchesAndThePatientsOwnActions_areLeftOut() {
        assertThat(Arrays.stream(AuditAction.values()).filter(a -> PatientActivity.of(a).equals(Optional.empty())))
                .containsExactlyInAnyOrder(AuditAction.SEARCH_RESULT_SHOWN, AuditAction.PORTAL_VIEW_HISTORY,
                        AuditAction.PORTAL_EXPORT_HISTORY, AuditAction.PORTAL_VIEW_VISIT, AuditAction.PORTAL_VIEW_ALLERGIES,
                        AuditAction.PATIENT_REVIEW_CONFIRMED, AuditAction.PATIENT_REVIEW_DISPUTED);
        assertThat(PatientActivity.shownActions())
                .isEqualTo(SHOWN.keySet().stream().map(Enum::name).collect(Collectors.toSet()));
    }
}
