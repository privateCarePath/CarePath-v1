package com.carepath.web.dto;

/** The new facility's id and status. Never the admin's email or name. */
public record OnboardFacilityResponse(Long facilityId, String verificationStatus) {
}
