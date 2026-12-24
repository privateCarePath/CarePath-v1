package com.carepath.service;

import com.carepath.domain.AppUser;
import com.carepath.domain.Person;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.web.dto.InviteRequest;
import com.carepath.web.dto.InviteResponse;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff credentials: read one, invite one, re-invite one. The repository is
 * tenant-filtered, so another facility's user is not found (404).
 *
 * <p>Invite (STF-R1), changed from legacy: the credential has no password at all
 * until acceptance (A1, nullable hash) instead of a random placeholder; the person
 * is always new (D13); the response carries the one-time link (D14).
 */
@Service
public class UserService {

    private final AppUserRepository users;
    private final StaffRoleRepository staffRoles;
    private final PersonIdentityService persons;
    private final InviteService invites;

    public UserService(AppUserRepository users, StaffRoleRepository staffRoles, PersonIdentityService persons,
                       InviteService invites) {
        this.users = users;
        this.staffRoles = staffRoles;
        this.persons = persons;
        this.invites = invites;
    }

    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public UserProfileResponse getUser(long id) {
        return users.findById(id)
                .map(UserProfileResponse::from)
                .orElseThrow(() -> new DomainException(DomainError.USER_NOT_FOUND));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public InviteResponse invite(InviteRequest request) {
        long clinicId = CurrentStaff.clinicId();
        String email = PersonIdentityService.normalizeEmail(request.email());
        String specialty = request.specialty() == null || request.specialty().isBlank()
                ? null : request.specialty().trim();
        if (request.staffTypes().stream().anyMatch(StaffType::requiresSpecialty) && specialty == null) {
            throw new DomainException(DomainError.DOCTOR_SPECIALTY_REQUIRED);
        }
        if (users.findByEmail(email).isPresent()) {
            throw new DomainException(DomainError.EMAIL_TAKEN);
        }
        Person person = persons.createWithoutNationalId(request.fullName(), email);

        AppUser user = new AppUser();
        user.setPersonId(person.getId());
        user.setFullName(person.getFullName());
        user.setEmail(email);
        user.setSpecialty(specialty);
        user.setActive(false);
        user = users.save(user);

        // One PENDING grant per role; the specialty belongs on the DOCTOR grant only.
        Long firstGrantId = null;
        for (StaffType type : request.staffTypes()) {
            StaffRole grant = new StaffRole();
            grant.setPersonId(person.getId());
            grant.setClinicId(clinicId);
            grant.setAppUserId(user.getId());
            grant.setStaffType(type.name());
            grant.setStatus(StaffRoleStatus.PENDING.name());
            grant.setSpecialty(type.requiresSpecialty() ? specialty : null);
            grant = staffRoles.save(grant);
            if (firstGrantId == null) {
                firstGrantId = grant.getId();
            }
        }

        IssuedInvite invite = invites.issue(clinicId, user.getId(), CurrentStaff.caller().userId());
        return new InviteResponse(user.getId(), firstGrantId, invite.inviteUrl(), invite.expiresAt());
    }

    /** A new link for a user who has not accepted yet; the old link stops working. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public InviteResponse reinvite(long userId) {
        long clinicId = CurrentStaff.clinicId();
        AppUser user = users.findById(userId).orElseThrow(() -> new DomainException(DomainError.USER_NOT_FOUND));
        if (user.isActive()) {
            throw new DomainException(DomainError.USER_ALREADY_ACTIVE);
        }
        IssuedInvite invite = invites.issue(clinicId, user.getId(), CurrentStaff.caller().userId());
        return new InviteResponse(user.getId(), null, invite.inviteUrl(), invite.expiresAt());
    }
}
