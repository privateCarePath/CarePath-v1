package com.carepath.service;

import java.util.Comparator;
import java.util.List;

import com.carepath.domain.AppUser;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.licence.LicenceStatus;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.DoctorLicenceRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.web.dto.InviteLinkResponse;
import com.carepath.web.dto.StaffMemberResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One staff member, for the clinic's administrators: their page and a link to set a new password.
 * Both need a role held here now. Anyone else, another clinic's staff included, is
 * {@code STAFF_ROLE_NOT_FOUND}.
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class StaffMemberService {

    private final StaffRoleRepository staffRoles;
    private final AppUserRepository users;
    private final FacilityRepository facilities;
    private final VisitRepository visits;
    private final InviteService invites;
    private final DoctorLicenceRepository licences;

    public StaffMemberService(StaffRoleRepository staffRoles, AppUserRepository users, FacilityRepository facilities,
                              VisitRepository visits, InviteService invites,
                              DoctorLicenceRepository licences) {
        this.staffRoles = staffRoles;
        this.users = users;
        this.facilities = facilities;
        this.visits = visits;
        this.invites = invites;
        this.licences = licences;
    }

    @Transactional(readOnly = true)
    public StaffMemberResponse person(long personId) {
        List<StaffRole> roles = activeRoles(personId, CurrentStaff.clinicId());
        AppUser login = loginOf(roles);
        VisitRepository.Recorded recorded = visits.recordedBy(login.getId());
        return new StaffMemberResponse(personId, login.getFullName(), login.getEmail(), isCaller(personId),
                views(roles), recorded.getTotal(), recorded.getLastAt(), licenceStatus(roles, login));
    }

    /**
     * A link with which this person sets a new password (STP-5, STP-6). It opens no role, and the
     * password they have keeps working until it is used. The clinic row is locked first, as in a
     * removal, so a removal and a link never cross and two links are made one after the other.
     */
    @Transactional
    public InviteLinkResponse passwordLink(long personId) {
        long clinicId = CurrentStaff.clinicId();
        facilities.lockById(clinicId).orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        AppUser login = loginOf(activeRoles(personId, clinicId));
        if (isCaller(personId)) {
            throw new DomainException(DomainError.OWN_PASSWORD_LINK);
        }
        IssuedInvite link = invites.issuePasswordLink(clinicId, login.getId(), CurrentStaff.caller().userId());
        return new InviteLinkResponse(link.inviteUrl(), link.expiresAt());
    }

    /** Null for someone who is no doctor here. */
    private LicenceStatus licenceStatus(List<StaffRole> roles, AppUser login) {
        boolean doctor = roles.stream().anyMatch(role -> role.type() == StaffType.DOCTOR);
        return doctor ? LicenceStatus.of(licences.findLatest(login.getId())) : null;
    }

    /** In the order the screens show roles, which is that of {@link com.carepath.domain.StaffType}. */
    static List<StaffMemberResponse.Role> views(List<StaffRole> roles) {
        return roles.stream()
                .sorted(Comparator.comparing(StaffRole::type))
                .map(role -> new StaffMemberResponse.Role(role.type(), role.getSpecialty(), role.getCreatedAt()))
                .toList();
    }

    private static boolean isCaller(long personId) {
        AuthenticatedUser caller = CurrentStaff.caller();
        return caller.personId() == personId;
    }

    private List<StaffRole> activeRoles(long personId, long clinicId) {
        List<StaffRole> roles = staffRoles.findByPersonAndClinicAndStatus(personId, clinicId,
                StaffRoleStatus.ACTIVE.name());
        if (roles.isEmpty()) {
            throw new DomainException(DomainError.STAFF_ROLE_NOT_FOUND);
        }
        return roles;
    }

    /** The login behind the roles. A person has one per clinic. */
    private AppUser loginOf(List<StaffRole> roles) {
        return roles.stream().map(StaffRole::getAppUserId).filter(java.util.Objects::nonNull).findFirst()
                .flatMap(users::findById).filter(AppUser::isActive)
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
    }
}
