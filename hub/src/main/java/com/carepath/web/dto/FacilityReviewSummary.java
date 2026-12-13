package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.domain.Facility;

/** A facility as the platform console shows it. Legacy shape. */
public record FacilityReviewSummary(
        Long id,
        String name,
        String type,
        String address,
        String licenseNumber,
        String verificationStatus,
        OffsetDateTime verifiedAt,
        Long verifiedBy,
        String rejectionReason,
        OffsetDateTime createdAt) {

    public static FacilityReviewSummary from(Facility facility) {
        return new FacilityReviewSummary(
                facility.getId(),
                facility.getName(),
                facility.getType(),
                facility.getAddress(),
                facility.getLicenseNumber(),
                facility.getVerificationStatus(),
                facility.getVerifiedAt(),
                facility.getVerifiedBy(),
                facility.getRejectionReason(),
                facility.getCreatedAt());
    }
}
