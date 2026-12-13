package com.carepath.service;

import com.carepath.domain.Person;
import com.carepath.domain.StaffRole;
import com.carepath.repository.PersonRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.web.dto.StaffProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A staff member's professional profile, read inside the caller's clinic only.
 * Authored visits and their exclusions (STF-R8) arrive with visits in A5; the
 * doctor-credential status in A10.
 */
@Service
public class StaffProfileService {

    private final StaffRoleRepository staffRoles;
    private final PersonRepository persons;

    public StaffProfileService(StaffRoleRepository staffRoles, PersonRepository persons) {
        this.staffRoles = staffRoles;
        this.persons = persons;
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional(readOnly = true)
    public StaffProfileResponse profile(long staffRoleId) {
        long clinicId = CurrentStaff.clinicId();
        StaffRole grant = staffRoles.findByIdAndClinicId(staffRoleId, clinicId)
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        Person person = persons.findById(grant.getPersonId())
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        return new StaffProfileResponse(
                grant.getId(),
                grant.getPersonId(),
                person.getFullName(),
                grant.getStaffType(),
                grant.getSpecialty(),
                grant.getJobTitle(),
                grant.getStatus(),
                grant.getCreatedAt());
    }
}
