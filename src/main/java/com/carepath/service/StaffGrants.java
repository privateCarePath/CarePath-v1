package com.carepath.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.security.AuthenticatedUser;

import org.springframework.stereotype.Component;

/** The caller's grants as they are now: the token's roles outlive a grant that was revoked after sign-in. */
@Component
public class StaffGrants {

    private final StaffRoleRepository grants;

    public StaffGrants(StaffRoleRepository grants) {
        this.grants = grants;
    }

    /** The caller's active grant of one of these types at the bound clinic. */
    public Optional<Long> active(StaffType... types) {
        AuthenticatedUser caller = CurrentStaff.caller();
        return grants.findByPersonAndClinicAndStatus(caller.personId(), CurrentStaff.clinicId(), "ACTIVE").stream()
                .filter(r -> List.of(types).contains(r.type()) && Objects.equals(r.getAppUserId(), caller.userId()))
                .map(StaffRole::getId)
                .findFirst();
    }
}
