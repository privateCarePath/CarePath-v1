package com.carepath.licence;

/**
 * The operator's two checks before verifying a doctor (LIC-10): the syndicate lists the name and the
 * specialty fits, and they saw the syndicate card with the same name and number. Recorded with the decision.
 */
public enum DoctorCheck {
    REGISTER, CARD
}
