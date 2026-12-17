package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.domain.Facility;
import com.carepath.service.FirstAdminStatus;

/** A facility as the platform console shows it. Legacy shape. */
public record FacilityReviewSummary(
        Long id,
        String name,
        String type,
        String address,
        String phone,
        String licenseNumber,
        String verificationStatus,
        OffsetDateTime verifiedAt,
        Long verifiedBy,
        String rejectionReason,
        OffsetDateTime createdAt,
        FirstAdminStatus firstAdminStatus) {

    /** A decision's response: the first admin's status is not looked up there. */
    public static FacilityReviewSummary from(Facility facility) {
        return from(facility, null);
    }

    public static FacilityReviewSummary from(Facility facility, FirstAdminStatus firstAdminStatus) {
        return new FacilityReviewSummary(
                facility.getId(),
                facility.getName(),
                facility.getType(),
                facility.getAddress(),
                facility.getPhone(),
                facility.getLicenseNumber(),
                facility.getVerificationStatus(),
                facility.getVerifiedAt(),
                facility.getVerifiedBy(),
                facility.getRejectionReason(),
                facility.getCreatedAt(),
                firstAdminStatus);
    }
}
