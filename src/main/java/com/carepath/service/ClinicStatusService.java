package com.carepath.service;

import com.carepath.repository.FacilityRepository;
import com.carepath.web.dto.ClinicStatusResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The caller's own clinic and its review status (disadvantage #4). Tenant from the principal. */
@Service
public class ClinicStatusService {

    private final FacilityRepository facilities;

    public ClinicStatusService(FacilityRepository facilities) {
        this.facilities = facilities;
    }

    @Transactional(readOnly = true)
    public ClinicStatusResponse status() {
        var facility = facilities.findById(CurrentStaff.clinicId())
                .orElseThrow(() -> new DomainException(DomainError.FACILITY_NOT_FOUND));
        return new ClinicStatusResponse(facility.getVerificationStatus(), facility.getCreatedAt());
    }
}
