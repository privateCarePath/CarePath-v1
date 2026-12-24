package com.carepath.service;

import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.domain.AppUser;
import com.carepath.domain.Person;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PersonRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.web.dto.FormerStaffEntry;
import com.carepath.web.dto.PendingStaffInvite;
import com.carepath.web.dto.StaffRosterEntry;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A clinic admin's view of their staff: the roster, the invites not yet accepted,
 * and revoke. Every read and write names the caller's clinic (TEN-R8), so another
 * clinic's grant is simply not found (404).
 *
 * <p>Not ported (D11): approve and reject. Every PENDING grant comes from an
 * invite and is activated by accepting it (A2). The audit of the acting admin's
 * grant (STF-R6) needs {@code access_log} and arrives in A3.
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class ClinicStaffService {

    private final StaffRoleRepository staffRoles;
    private final AppUserRepository users;
    private final PersonRepository persons;
    private final FacilityRepository facilities;
    private final EmailNotifier emailNotifier;
    private final NotificationDispatcher notifications;
    private final SessionStates sessionStates;
    private final InviteService invites;

    public ClinicStaffService(StaffRoleRepository staffRoles,
                              AppUserRepository users,
                              PersonRepository persons,
                              FacilityRepository facilities,
                              EmailNotifier emailNotifier,
                              NotificationDispatcher notifications,
                              SessionStates sessionStates,
                              InviteService invites) {
        this.staffRoles = staffRoles;
        this.users = users;
        this.persons = persons;
        this.facilities = facilities;
        this.emailNotifier = emailNotifier;
        this.notifications = notifications;
        this.sessionStates = sessionStates;
        this.invites = invites;
    }

    /**
     * Cancels an invite not yet accepted: PENDING → REJECTED ("invite cancelled"),
     * and its link stops working (A1 carry R10). A grant that isn't PENDING is 409;
     * another clinic's is 404. No session eviction: a PENDING grant never authorizes.
     */
    @Transactional
    public void cancel(long roleId) {
        long clinicId = CurrentStaff.clinicId();
        StaffRole grant = staffRoles.findByIdAndClinicId(roleId, clinicId)
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        if (staffRoles.cancelPending(grant.getId(), clinicId) == 0) {
            throw new DomainException(DomainError.STAFF_ROLE_NOT_PENDING);
        }
        if (grant.getAppUserId() != null) {
            invites.supersede(grant.getAppUserId());
        }
    }

    @Transactional(readOnly = true)
    public List<StaffRosterEntry> roster() {
        long clinicId = CurrentStaff.clinicId();
        List<StaffRole> active = ListCap.enforce("staff roster",
                staffRoles.findByClinicAndStatusLimited(clinicId, StaffRoleStatus.ACTIVE.name(), ListCap.limit()));
        Map<Long, Person> people = peopleFor(active);
        return active.stream().map(grant -> new StaffRosterEntry(
                grant.getId(),
                grant.getAppUserId(),
                grant.getPersonId(),
                fullName(people, grant),
                grant.getStaffType(),
                grant.getSpecialty(),
                grant.getJobTitle(),
                grant.getCreatedAt())).toList();
    }

    /** Invites this clinic has sent that are not yet accepted (D11). */
    @Transactional(readOnly = true)
    public List<PendingStaffInvite> pending() {
        long clinicId = CurrentStaff.clinicId();
        List<StaffRole> invites = ListCap.enforce("pending staff invites",
                staffRoles.findByClinicAndStatusLimited(clinicId, StaffRoleStatus.PENDING.name(), ListCap.limit()));
        Map<Long, Person> people = peopleFor(invites);
        Map<Long, OffsetDateTime> expiries = this.invites.openInviteExpiries(clinicId,
                invites.stream().map(StaffRole::getAppUserId).filter(java.util.Objects::nonNull).distinct().toList());
        return invites.stream().map(grant -> {
            Person person = people.get(grant.getPersonId());
            return new PendingStaffInvite(
                    grant.getId(),
                    grant.getAppUserId(),
                    grant.getPersonId(),
                    grant.getStaffType(),
                    person == null ? null : person.getFullName(),
                    person == null ? null : person.getEmail(),
                    grant.getSpecialty(),
                    grant.getJobTitle(),
                    grant.getCreatedAt(),
                    grant.getAppUserId() == null ? null : expiries.get(grant.getAppUserId()));
        }).toList();
    }

    /** People who worked here and don't now, with the roles taken from them (STP-10). */
    @Transactional(readOnly = true)
    public List<FormerStaffEntry> former() {
        long clinicId = CurrentStaff.clinicId();
        List<AppUser> logins = ListCap.enforce("former staff", users.findFormer(ListCap.limit()));
        if (logins.isEmpty()) {
            return List.of();
        }
        Map<Long, Set<StaffType>> taken = new HashMap<>();
        staffRoles.findTakenAway(clinicId, logins.stream().map(AppUser::getId).toList()).forEach(role ->
                taken.computeIfAbsent(role.getAppUserId(), id -> EnumSet.noneOf(StaffType.class)).add(role.type()));
        return logins.stream().map(login -> new FormerStaffEntry(login.getPersonId(), login.getFullName(),
                login.getEmail(), List.copyOf(taken.getOrDefault(login.getId(), Set.of())))).toList();
    }

    /**
     * Revokes an ACTIVE grant: ACTIVE → REJECTED with a reason (STF-R5).
     *
     * <p><strong>Change from legacy:</strong> legacy counted the active admins and
     * then saved, so two admins revoking each other at once could both pass the
     * count and leave the clinic with none. Here the facility row is locked first
     * ({@code SELECT … FOR UPDATE}), so revokes in one clinic run one at a time and
     * each sees the previous one's commit. The status change itself is a
     * conditional update ({@code … WHERE status = 'ACTIVE'}).
     *
     * <p>The email goes out after commit and cannot undo the revoke (STF-R7).
     */
    @Transactional
    public void revoke(long roleId, String reason) {
        long clinicId = CurrentStaff.clinicId();
        facilities.lockById(clinicId).orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));

        StaffRole grant = staffRoles.findByIdAndClinicId(roleId, clinicId)
                .orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));
        if (!grant.isActive()) {
            throw new DomainException(DomainError.STAFF_ROLE_NOT_ACTIVE);
        }
        if (grant.type() == StaffType.ADMIN && staffRoles.countOtherActiveAdmins(clinicId, grant.getId()) == 0) {
            throw new DomainException(DomainError.LAST_ADMIN);
        }
        String trimmed = reason.trim();
        if (staffRoles.revokeActive(grant.getId(), clinicId, trimmed) == 0) {
            throw new DomainException(DomainError.STAFF_ROLE_NOT_ACTIVE);
        }

        // The revoked type must stop working on the holder's next request, not at
        // token expiry (A2): drop their cached session state once this commits.
        if (grant.getAppUserId() != null) {
            sessionStates.evictStaffAfterCommit(grant.getAppUserId());
        }

        long grantId = grant.getId();
        persons.findById(grant.getPersonId()).ifPresent(person ->
                notifications.afterCommit("staff-role revocation for grant #" + grantId,
                        () -> emailNotifier.notifyStaffRoleRejected(person, clinicId, trimmed)));
    }

    /**
     * Removes a person from the caller's clinic in one step (disadvantage #5): every
     * ACTIVE grant becomes REJECTED with the reason, every PENDING grant is cancelled
     * and their open invite link closed, all in one transaction or none of it.
     *
     * <p>Like {@link #revoke}, the clinic row is locked first, so removals in one
     * clinic run one at a time and the last-admin check sees every earlier commit.
     * The check is for the whole person: if they hold ADMIN and no other active
     * admin would remain, nothing changes ({@code LAST_ADMIN}). A grant that changed
     * between the read and its conditional update rolls everything back
     * ({@code STAFF_ROLE_NOT_ACTIVE}), so nobody is left half removed.
     *
     * <p>A person with no grant here is {@code STAFF_ROLE_NOT_FOUND}, also another
     * clinic's person; one with only PENDING grants is an invite, not staff, and is
     * {@code STAFF_ROLE_NOT_ACTIVE} (the Invites tab cancels it).
     */
    @Transactional
    public void removePerson(long personId, String reason) {
        long clinicId = CurrentStaff.clinicId();
        facilities.lockById(clinicId).orElseThrow(() -> new DomainException(DomainError.STAFF_ROLE_NOT_FOUND));

        List<StaffRole> active = staffRoles.findByPersonAndClinicAndStatus(personId, clinicId,
                StaffRoleStatus.ACTIVE.name());
        List<StaffRole> pending = staffRoles.findByPersonAndClinicAndStatus(personId, clinicId,
                StaffRoleStatus.PENDING.name());
        if (active.isEmpty()) {
            boolean known = !pending.isEmpty() || staffRoles.findByPersonId(personId).stream()
                    .anyMatch(g -> g.getClinicId().equals(clinicId));
            throw new DomainException(known ? DomainError.STAFF_ROLE_NOT_ACTIVE : DomainError.STAFF_ROLE_NOT_FOUND);
        }
        for (StaffRole grant : active) {
            if (grant.type() == StaffType.ADMIN && staffRoles.countOtherActiveAdmins(clinicId, grant.getId()) == 0) {
                throw new DomainException(DomainError.LAST_ADMIN);
            }
        }

        String trimmed = reason.trim();
        for (StaffRole grant : active) {
            if (staffRoles.revokeActive(grant.getId(), clinicId, trimmed) == 0) {
                throw new DomainException(DomainError.STAFF_ROLE_NOT_ACTIVE);
            }
        }
        for (StaffRole grant : pending) {
            if (staffRoles.cancelPending(grant.getId(), clinicId) == 0) {
                throw new DomainException(DomainError.STAFF_ROLE_NOT_ACTIVE);
            }
        }

        Set<Long> logins = new TreeSet<>();
        active.forEach(g -> { if (g.getAppUserId() != null) logins.add(g.getAppUserId()); });
        pending.forEach(g -> { if (g.getAppUserId() != null) logins.add(g.getAppUserId()); });
        for (long userId : logins) {
            invites.supersede(userId);
            // Their roles must stop working on the next request, not at token expiry (A2).
            sessionStates.evictStaffAfterCommit(userId);
        }

        persons.findById(personId).ifPresent(person ->
                notifications.afterCommit("staff removal of person #" + personId,
                        () -> emailNotifier.notifyStaffRoleRejected(person, clinicId, trimmed)));
    }

    private Map<Long, Person> peopleFor(List<StaffRole> grants) {
        List<Long> ids = grants.stream().map(StaffRole::getPersonId).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return persons.findAllById(ids).stream().collect(Collectors.toMap(Person::getId, Function.identity()));
    }

    private static String fullName(Map<Long, Person> people, StaffRole grant) {
        Person person = people.get(grant.getPersonId());
        return person == null ? null : person.getFullName();
    }
}
