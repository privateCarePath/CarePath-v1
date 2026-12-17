package com.carepath.web.dto;

import com.carepath.domain.Facility;

/**
 * A public facility search hit: these five fields and nothing else. The status
 * (PENDING or VERIFIED) lets the sign-in form tag a clinic that is still waiting
 * for review.
 */
public record FacilitySearchResult(Long id, String name, String type, String address, String verificationStatus) {

    public static FacilitySearchResult from(Facility facility) {
        return new FacilitySearchResult(facility.getId(), facility.getName(), facility.getType(),
                facility.getAddress(), facility.getVerificationStatus());
    }
}
