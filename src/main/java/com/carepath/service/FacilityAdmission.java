package com.carepath.service;

import java.util.Set;

import com.carepath.domain.Facility;
import com.carepath.domain.StaffType;
import com.carepath.repository.FacilityRepository;

import org.springframework.stereotype.Component;

/**
 * Who may hold a session at a clinic (AUTH-R10, disadvantage #4). A VERIFIED clinic
 * admits anyone with an active grant. A PENDING clinic admits only holders of the ADMIN
 * role, so its owner can set up before the platform verifies it; what they can reach then
 * is limited per request by {@code FacilityVerificationFilter}. REJECTED, SUSPENDED and
 * unknown clinics admit no one. Sign-in, invite acceptance and refresh all ask here.
 */
@Component
public class FacilityAdmission {

    private final FacilityRepository facilities;

    public FacilityAdmission(FacilityRepository facilities) {
        this.facilities = facilities;
    }

    /** Throws {@code FACILITY_NOT_VERIFIED} unless the clinic admits someone holding {@code activeTypes}. */
    public void require(long facilityId, Set<StaffType> activeTypes) {
        Facility facility = facilities.findById(facilityId).orElse(null);
        boolean admitted = facility != null
                && (facility.isVerified() || facility.isPending() && activeTypes.contains(StaffType.ADMIN));
        if (!admitted) {
            throw new DomainException(DomainError.FACILITY_NOT_VERIFIED);
        }
    }
}
