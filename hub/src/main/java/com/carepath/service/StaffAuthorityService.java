package com.carepath.service;

import java.util.EnumSet;
import java.util.Set;

import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.repository.StaffRoleRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a person may do in a clinic right now: the types of their ACTIVE grants.
 * Legacy fell back to {@code app_user.role} for grant-less users; that column is
 * gone (D12) and every A1 user has grants, so there is no fallback.
 */
@Service
public class StaffAuthorityService {

    private final StaffRoleRepository staffRoles;

    public StaffAuthorityService(StaffRoleRepository staffRoles) {
        this.staffRoles = staffRoles;
    }

    @Transactional(readOnly = true)
    public Set<StaffType> activeStaffTypes(long personId, long clinicId) {
        Set<StaffType> types = EnumSet.noneOf(StaffType.class);
        for (StaffRole grant : staffRoles.findByPersonAndClinicAndStatus(personId, clinicId,
                StaffRoleStatus.ACTIVE.name())) {
            types.add(grant.type());
        }
        return types;
    }
}
