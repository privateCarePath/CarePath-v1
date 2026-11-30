package com.carepath.domain;

/**
 * Where a facility stands in platform review. Only {@link #VERIFIED} authorizes:
 * PENDING, REJECTED and SUSPENDED all grant nothing (TEN-R9).
 */
public enum FacilityVerificationStatus {
    PENDING,
    VERIFIED,
    REJECTED,
    SUSPENDED
}
