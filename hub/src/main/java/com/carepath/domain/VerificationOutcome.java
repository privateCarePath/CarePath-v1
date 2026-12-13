package com.carepath.domain;

/** The result of one identity check, or its later revocation (D17). */
public enum VerificationOutcome {
    /** The card matches the person's fingerprint, or was attached to them now. */
    VERIFIED,
    /** The person already has a fingerprint and this card is not it. */
    MISMATCH,
    /** The card's fingerprint already belongs to another person. */
    IN_USE,
    /** A clinic admin undid the verification. */
    REVOKED
}
