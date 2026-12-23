package com.carepath.portal;

/** Whether the patient has finished setting up their portal account. */
public enum PatientAccountStatus {
    /** Created at a desk; no email or password yet. */
    PENDING_SETUP,
    ACTIVE
}
