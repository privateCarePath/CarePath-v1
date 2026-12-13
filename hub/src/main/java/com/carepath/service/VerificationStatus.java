package com.carepath.service;

import java.time.OffsetDateTime;

import com.carepath.domain.VerificationMethod;

/**
 * Whether a person's identity is verified now (D17): true only while their newest
 * {@code identity_verification} row is VERIFIED. Carries how, where and when, and
 * never anything about the number.
 */
public record VerificationStatus(boolean verified, VerificationMethod method, Long facilityId, OffsetDateTime at) {

    public static VerificationStatus notVerified() {
        return new VerificationStatus(false, null, null, null);
    }
}
