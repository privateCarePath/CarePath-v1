package com.carepath.service;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.carepath.domain.AppUser;
import com.carepath.domain.Facility;
import com.carepath.domain.FacilityVerificationStatus;
import com.carepath.domain.Person;
import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffRoleStatus;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PlatformAdminAuditLogRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.tenant.TenantScope;
import com.carepath.web.dto.FacilityDetail;
import com.carepath.web.dto.FacilityReviewSummary;
import com.carepath.web.dto.OnboardFacilityRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform operator's facility work: listing, one-call onboarding (D10), and
 * the verify / reject / suspend decisions (STF-R11). No tenant is bound on the
 * platform realm.
 *
 * <h2>Decisions are transitions</h2>
 * Each decision is one conditional {@code UPDATE … WHERE verification_status IN
 * (allowed)} plus one audit row, in one transaction. A repeated or concurrent
 * decision updates nothing and gets {@code 409 FACILITY_STATE_CHANGED}.
 *
 * <p><strong>Change from legacy:</strong> legacy loaded, set and saved with no
 * precondition, so any status could move to any other and two concurrent
 * decisions both landed. The allowed set is now
 * PENDING → VERIFIED | REJECTED, VERIFIED → SUSPENDED, SUSPENDED → VERIFIED.
 * Legacy moves that are gone: re-deciding the same status, REJECTED → anything
 * (a rejected clinic is onboarded again), VERIFIED → REJECTED (suspend instead),
 * and PENDING → SUSPENDED.
 */
@Service
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class PlatformAdminService {

    private static final Logger log = LoggerFactory.getLogger(PlatformAdminService.class);

    private final FacilityRepository facilities;
    private final PersonIdentityService persons;
    private final AppUserRepository users;
    private final StaffRoleRepository staffRoles;
    private final PlatformAdminAuditWriter audit;
    private final InviteService invites;
    private final PlatformAdminAuditLogRepository auditLog;

    /** The new facility and its first admin's one-time invite (D10, D14). */
    public record Onboarded(Facility facility, IssuedInvite invite) {
    }

    public PlatformAdminService(FacilityRepository facilities,
                                PersonIdentityService persons,
                                AppUserRepository users,
                                StaffRoleRepository staffRoles,
                                PlatformAdminAuditWriter audit,
                                InviteService invites,
                                PlatformAdminAuditLogRepository auditLog) {
        this.facilities = facilities;
        this.persons = persons;
        this.users = users;
        this.staffRoles = staffRoles;
        this.audit = audit;
        this.invites = invites;
        this.auditLog = auditLog;
    }

    @Transactional(readOnly = true)
    public List<Facility> listFacilities(FacilityVerificationStatus status) {
        return ListCap.enforce("platform facilities", status == null
                ? facilities.findAllByOrderByIdAsc(ListCap.limit())
                : facilities.findByVerificationStatusOrderByIdAsc(status.name(), ListCap.limit()));
    }

    /**
     * D10: the facility (PENDING), the first admin's person (D13: always new), an
     * inactive credential with no password, and a PENDING ADMIN grant, in one
     * transaction, plus one ONBOARD audit row. Any failure leaves none of it.
     */
    @Transactional
    public Onboarded onboard(OnboardFacilityRequest request, long platformAdminId) {
        OnboardFacilityRequest.FirstAdmin firstAdmin = request.firstAdmin();
        String specialty = firstAdmin.specialty() == null || firstAdmin.specialty().isBlank()
                ? null : firstAdmin.specialty().trim();
        if (firstAdmin.isAlsoDoctor() && specialty == null) {
            throw new DomainException(DomainError.DOCTOR_SPECIALTY_REQUIRED);
        }
        requireLicenceFree(request.licenseNumber());
        Facility facility = new Facility();
        facility.setType(request.type().name());
        facility.setName(request.name().trim());
        facility.setAddress(request.address());
        facility.setPhone(request.phone());
        facility.setTimezone(request.timezone());
        facility.setLicenseNumber(blankToNull(request.licenseNumber()));
        facility = facilities.save(facility);

        Person person = persons.createWithoutNationalId(request.firstAdmin().fullName(), request.firstAdmin().email());

        AppUser user;
        StaffRole grant;
        // The platform realm binds no tenant; the new facility's rows are written
        // under its own scope, so the tenant stamp and pin come from it.
        try (var scope = TenantScope.bind(facility.getId())) {
            user = new AppUser();
            user.setPersonId(person.getId());
            user.setFullName(person.getFullName());
            user.setEmail(person.getEmail());
            user.setActive(false); // no password until the invite is accepted (A2)
            if (firstAdmin.isAlsoDoctor()) {
                user.setSpecialty(specialty);
            }
            user = users.save(user);

            grant = new StaffRole();
            grant.setPersonId(person.getId());
            grant.setClinicId(facility.getId());
            grant.setAppUserId(user.getId());
            grant.setStaffType(StaffType.ADMIN.name());
            grant.setStatus(StaffRoleStatus.PENDING.name());
            grant = staffRoles.save(grant);

            if (firstAdmin.isAlsoDoctor()) {
                StaffRole doctor = new StaffRole();
                doctor.setPersonId(person.getId());
                doctor.setClinicId(facility.getId());
                doctor.setAppUserId(user.getId());
                doctor.setStaffType(StaffType.DOCTOR.name());
                doctor.setStatus(StaffRoleStatus.PENDING.name());
                doctor.setSpecialty(specialty);
                staffRoles.save(doctor);
            }
        }

        audit.recordDecision(PlatformAdminAuditAction.ONBOARD, platformAdminId, facility.getId(), null);
        return new Onboarded(facility, onboarded(facility, user, grant));
    }

    /**
     * Refuses a licence that a live clinic holds ({@code FACILITY_LICENSE_EXISTS}).
     * Onboarding checks first; the V8 unique index is the backstop for two operators
     * at once, and the controller calls this again after that rollback to name the holder.
     */
    @Transactional(readOnly = true)
    public void requireLicenceFree(String licence) {
        facilities.findLiveByLicenceKeyOf(licence).stream().findFirst().ifPresent(row -> {
            throw new LicenceTakenException(new LicenceTakenException.Holder(
                    ((Number) row[0]).longValue(), (String) row[1], (String) row[2]));
        });
    }

    /**
     * Issues the first admin's invite (D14): the grant exists, the credential has
     * no password, and the link goes back to the platform admin once. A double
     * submit creates two facilities; the console is low-volume, so that is
     * accepted rather than adding an idempotency key.
     */
    private IssuedInvite onboarded(Facility facility, AppUser user, StaffRole grant) {
        log.info("facility onboarded: facility={} user={} grant={}", facility.getId(), user.getId(), grant.getId());
        return invites.issue(facility.getId(), user.getId(), null);
    }

    /** The VERIFY history reason of a clinic verified from PENDING: the checks, in a fixed order. */
    static final String CHECKS_REASON = "checks:" + String.join(",",
            java.util.Arrays.stream(VerificationCheck.values()).map(Enum::name).toList());

    /**
     * Verifies a PENDING clinic, or reinstates a SUSPENDED one (#3). From PENDING the
     * clinic must carry a licence and a phone ({@code FACILITY_DETAILS_INCOMPLETE}) and
     * the operator must confirm all three checks ({@code VERIFICATION_CHECKS_REQUIRED}),
     * which the VERIFY row records, and every open invite of the clinic is given a full
     * invite lifetime from now, since its staff could not accept while it waited. A
     * reinstatement needs neither, and leaves invites as they are: the clinic was
     * verified once, and its suspension says why it stopped. The state read here only
     * picks the rule; the conditional update still decides, so a concurrent change is 409.
     */
    @Transactional
    public Facility verify(long facilityId, Set<VerificationCheck> checks, long platformAdminId) {
        Facility facility = facilities.findById(facilityId)
                .orElseThrow(() -> new DomainException(DomainError.FACILITY_NOT_FOUND));
        if (FacilityVerificationStatus.PENDING.name().equals(facility.getVerificationStatus())) {
            if (facility.getLicenseNumber() == null || facility.getPhone() == null) {
                throw new DomainException(DomainError.FACILITY_DETAILS_INCOMPLETE);
            }
            if (!checks.containsAll(Set.of(VerificationCheck.values()))) {
                throw new DomainException(DomainError.VERIFICATION_CHECKS_REQUIRED);
            }
            Facility verified = decide(facilityId, Set.of(FacilityVerificationStatus.PENDING),
                    FacilityVerificationStatus.VERIFIED, null, PlatformAdminAuditAction.VERIFY, CHECKS_REASON,
                    platformAdminId);
            invites.extendOpen(facilityId);
            return verified;
        }
        return decide(facilityId, Set.of(FacilityVerificationStatus.SUSPENDED), FacilityVerificationStatus.VERIFIED,
                null, PlatformAdminAuditAction.VERIFY, null, platformAdminId);
    }

    @Transactional
    public Facility reject(long facilityId, String reason, long platformAdminId) {
        String trimmed = reason.trim();
        return decide(facilityId, Set.of(FacilityVerificationStatus.PENDING),
                FacilityVerificationStatus.REJECTED, trimmed, PlatformAdminAuditAction.REJECT, trimmed, platformAdminId);
    }

    /** A suspension's reason lives only on the audit row; rejection_reason stays scoped to REJECTED. */
    @Transactional
    public Facility suspend(long facilityId, String reason, long platformAdminId) {
        return decide(facilityId, Set.of(FacilityVerificationStatus.VERIFIED),
                FacilityVerificationStatus.SUSPENDED, null, PlatformAdminAuditAction.SUSPEND, reason, platformAdminId);
    }

    private Facility decide(long facilityId,
                            Set<FacilityVerificationStatus> from,
                            FacilityVerificationStatus to,
                            String rejectionReason,
                            PlatformAdminAuditAction action,
                            String auditReason,
                            long platformAdminId) {
        int updated = facilities.transition(facilityId, from.stream().map(Enum::name).toList(), to.name(),
                OffsetDateTime.now(), platformAdminId, rejectionReason);
        if (updated == 0) {
            // R8: nothing changed. A missing facility is 404; one in another state
            // (or decided a moment ago by someone else) is 409.
            throw new DomainException(facilities.existsById(facilityId)
                    ? DomainError.FACILITY_STATE_CHANGED
                    : DomainError.FACILITY_NOT_FOUND);
        }
        audit.recordDecision(action, platformAdminId, facilityId, auditReason);
        return facilities.findById(facilityId).orElseThrow(() -> new DomainException(DomainError.FACILITY_NOT_FOUND));
    }

    /**
     * Where each facility's first admin stands: the facility's oldest ADMIN grant
     * and its credential. One query for the whole page.
     */
    @Transactional(readOnly = true)
    public Map<Long, FirstAdminStatus> firstAdminStatuses(Collection<Long> facilityIds) {
        if (facilityIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, FirstAdminStatus> statuses = new HashMap<>();
        for (Object[] row : facilities.firstAdminStatuses(facilityIds)) {
            statuses.put(((Number) row[0]).longValue(), FirstAdminStatus.valueOf((String) row[1]));
        }
        return statuses;
    }

    /** The review page: the clinic, its first admin and the platform's decisions on it. */
    @Transactional(readOnly = true)
    public FacilityDetail detail(long facilityId) {
        Facility facility = facilities.findById(facilityId)
                .orElseThrow(() -> new DomainException(DomainError.FACILITY_NOT_FOUND));
        FirstAdminStatus status = firstAdminStatuses(List.of(facilityId)).getOrDefault(facilityId, FirstAdminStatus.NONE);
        FacilityDetail.FirstAdmin firstAdmin = facilities.firstAdmin(facilityId).stream().findFirst()
                .map(row -> new FacilityDetail.FirstAdmin((String) row[1], (String) row[2], status,
                        status == FirstAdminStatus.INVITED ? toOffsetDateTime(row[4]) : null))
                .orElse(null);
        List<FacilityDetail.HistoryEntry> history = auditLog.findByFacilityIdOrderByCreatedAtDescIdDesc(facilityId)
                .stream()
                .map(entry -> new FacilityDetail.HistoryEntry(entry.getAction(), entry.getCreatedAt(), entry.getReason()))
                .toList();
        return new FacilityDetail(FacilityReviewSummary.from(facility, status), firstAdmin, history);
    }

    /**
     * A new link for the clinic's first admin while they haven't joined; the old link
     * stops working. Audited as REINVITE.
     */
    @Transactional
    public IssuedInvite reinviteFirstAdmin(long facilityId, long platformAdminId) {
        if (!facilities.existsById(facilityId)) {
            throw new DomainException(DomainError.FACILITY_NOT_FOUND);
        }
        Object[] firstAdmin = facilities.firstAdmin(facilityId).stream().findFirst()
                .orElseThrow(() -> new DomainException(DomainError.USER_NOT_FOUND));
        if (Boolean.TRUE.equals(firstAdmin[3])) {
            throw new DomainException(DomainError.USER_ALREADY_ACTIVE);
        }
        long userId = ((Number) firstAdmin[0]).longValue();
        IssuedInvite invite = invites.issue(facilityId, userId, null);
        audit.recordDecision(PlatformAdminAuditAction.REINVITE, platformAdminId, facilityId, null);
        log.info("first admin re-invited: facility={} user={}", facilityId, userId);
        return invite;
    }

    private static OffsetDateTime toOffsetDateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof OffsetDateTime odt) {
            return odt;
        }
        if (value instanceof java.time.Instant instant) {
            return instant.atOffset(java.time.ZoneOffset.UTC);
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        throw new IllegalStateException("unexpected timestamp type " + value.getClass().getName());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
