package com.carepath.service;

import java.util.List;
import java.util.Optional;

import com.carepath.domain.AppUser;
import com.carepath.domain.Person;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.licence.LicenceRecheck;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.web.dto.InviteAgainRequest;
import com.carepath.web.dto.InviteRequest;
import com.carepath.web.dto.InviteResponse;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff credentials: read one, invite one, re-invite one, bring one back. The repository is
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
    private final FacilityRepository facilities;
    private final PersonIdentityService persons;
    private final InviteService invites;
    private final LicenceRecheck licenceRecheck;

    public UserService(AppUserRepository users, StaffRoleRepository staffRoles, FacilityRepository facilities,
                       PersonIdentityService persons, InviteService invites,
                       LicenceRecheck licenceRecheck) {
        this.users = users;
        this.staffRoles = staffRoles;
        this.facilities = facilities;
        this.persons = persons;
        this.invites = invites;
        this.licenceRecheck = licenceRecheck;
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
        long clinicId = lockClinic();
        String email = PersonIdentityService.normalizeEmail(request.email());
        String specialty = specialtyFor(request.staffTypes(), request.specialty());
        AppUser user = users.findByEmail(email).map(login -> neverJoined(login, clinicId)).orElseGet(AppUser::new);

        // A new person each time (D13), also for a login nobody ever used: it has no past to keep.
        Person person = persons.createWithoutNationalId(request.fullName(), email);
        user.setPersonId(person.getId());
        user.setFullName(person.getFullName());
        user.setEmail(email);
        return invite(user, clinicId, request.staffTypes(), specialty);
    }

    /**
     * Someone who left comes back (STP-10, STP-12): the same login, name and email, with only the roles
     * chosen now. The password they had stops working, and the invite sets a new one. A doctor who comes
     * back with another specialty has their licence checked again (LIC-5).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public InviteResponse inviteAgain(long personId, InviteAgainRequest request) {
        long clinicId = lockClinic();
        AppUser user = users.findFirstByPersonIdOrderById(personId)
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        if (isHere(personId, clinicId)) {
            throw new DomainException(DomainError.STAFF_STILL_HERE);
        }
        if (user.getPasswordHash() == null) {
            throw new DomainException(DomainError.STAFF_ROLE_NOT_FOUND);
        }
        String specialty = specialtyFor(request.staffTypes(), request.specialty());
        boolean changed = request.staffTypes().contains(StaffType.DOCTOR) && lastSpecialty(personId, clinicId)
                .filter(last -> !last.equalsIgnoreCase(specialty)).isPresent();
        InviteResponse invited = invite(user, clinicId, request.staffTypes(), specialty);
        if (changed) {
            licenceRecheck.specialtyChanged(invited.userId());
        }
        return invited;
    }

    /** Of the newest doctor role here, also one that was taken away or never joined. */
    private Optional<String> lastSpecialty(long personId, long clinicId) {
        return staffRoles.findByPersonId(personId).stream()
                .filter(role -> role.getClinicId() == clinicId && StaffType.DOCTOR.name().equals(role.getStaffType()))
                .reduce((older, newer) -> newer)
                .map(StaffRole::getSpecialty);
    }

    /** The login of an invite cancelled before it was used (STP-11). Anyone else's email is refused (STP-10). */
    private AppUser neverJoined(AppUser login, long clinicId) {
        if (isHere(login.getPersonId(), clinicId)) {
            throw new DomainException(DomainError.EMAIL_TAKEN);
        }
        if (login.getPasswordHash() != null) {
            throw new DomainException(DomainError.FORMER_STAFF_EMAIL);
        }
        return login;
    }

    /** Active, or invited and not yet joined. */
    private boolean isHere(long personId, long clinicId) {
        return !staffRoles.findByPersonAndClinicAndStatus(personId, clinicId, StaffRoleStatus.ACTIVE.name()).isEmpty()
                || !staffRoles.findByPersonAndClinicAndStatus(personId, clinicId, StaffRoleStatus.PENDING.name()).isEmpty();
    }

    /** One PENDING role each and a link. The specialty belongs on the DOCTOR role only. */
    private InviteResponse invite(AppUser login, long clinicId, List<StaffType> types, String specialty) {
        login.setSpecialty(specialty);
        login.setActive(false);
        AppUser user = users.save(login);
        Long firstGrantId = null;
        for (StaffType type : types) {
            StaffRole grant = new StaffRole();
            grant.setPersonId(user.getPersonId());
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

    /** As in a removal, the clinic's row comes first, so two invites for one person run one after the other. */
    private long lockClinic() {
        long clinicId = CurrentStaff.clinicId();
        facilities.lockById(clinicId).orElseThrow(() -> new DomainException(DomainError.FACILITY_NOT_FOUND));
        return clinicId;
    }

    private static String specialtyFor(List<StaffType> types, String typed) {
        String specialty = typed == null || typed.isBlank() ? null : typed.trim();
        if (types.stream().anyMatch(StaffType::requiresSpecialty) && specialty == null) {
            throw new DomainException(DomainError.DOCTOR_SPECIALTY_REQUIRED);
        }
        return specialty;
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
