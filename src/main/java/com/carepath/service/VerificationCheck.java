package com.carepath.service;

/**
 * The platform operator's three checks before verifying a PENDING clinic (#3): the
 * licence checked with the Ministry, the owner reached on the clinic phone, the
 * address confirmed. Recorded on the VERIFY history row.
 */
public enum VerificationCheck {
    LICENCE,
    PHONE,
    ADDRESS
}
