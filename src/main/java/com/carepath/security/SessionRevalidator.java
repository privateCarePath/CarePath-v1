package com.carepath.security;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.carepath.cache.SessionStateCache;
import com.carepath.domain.AppUser;
import com.carepath.domain.PlatformAdmin;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.portal.PatientAccount;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PlatformAdminRepository;
import com.carepath.service.StaffAuthorityService;
import com.carepath.tenant.TenantScope;

import org.springframework.stereotype.Component;

/**
 * Decides whether a token's claims still hold (legacy SessionRevalidationFilter's
 * logic, split out so the filter can be built inline in each chain).
 *
 * <ul>
 *   <li>Staff: the credential still exists in the token's facility and is active,
 *       and every type the token names is still an ACTIVE grant there.</li>
 *   <li>Platform: the admin still exists and is active.</li>
 *   <li>Patient: the portal account is set up, and no setup has finished since the token was issued.</li>
 * </ul>
 *
 * <p>The answer is cached in Redis for a few seconds, keyed by subject; writes
 * that remove authority evict it ({@code SessionStates}). The cache fails open: a
 * dead Redis means every request reads the database.
 */
@Component
public class SessionRevalidator {

    static final String STAFF_ACTIVE = "ACTIVE:";
    static final String PATIENT_VERSION = "PATIENT:";
    static final String VALID = "VALID";
    static final String REFUSED = "REFUSED";

    private final SessionStateCache cache;
    private final AppUserRepository users;
    private final PlatformAdminRepository platformAdmins;
    private final PatientAccountRepository patientAccounts;
    private final StaffAuthorityService staffAuthority;

    public SessionRevalidator(SessionStateCache cache, AppUserRepository users,
                              PlatformAdminRepository platformAdmins, PatientAccountRepository patientAccounts,
                              StaffAuthorityService staffAuthority) {
        this.cache = cache;
        this.users = users;
        this.platformAdmins = platformAdmins;
        this.patientAccounts = patientAccounts;
        this.staffAuthority = staffAuthority;
    }

    public boolean stillValid(Object principal) {
        if (principal instanceof AuthenticatedUser staff) {
            String state = cached(SessionStateCache.staffKey(staff.userId()), () -> staffState(staff));
            String current = STAFF_ACTIVE + staff.credentialVersion() + ":";
            if (!state.startsWith(current)) {
                return false;
            }
            String list = state.substring(current.length());
            Set<StaffType> activeNow = list.isEmpty() ? EnumSet.noneOf(StaffType.class)
                    : Arrays.stream(list.split(",")).map(StaffType::valueOf)
                            .collect(Collectors.toCollection(() -> EnumSet.noneOf(StaffType.class)));
            return activeNow.containsAll(staff.staffTypes());
        }
        if (principal instanceof PlatformAdminPrincipal operator) {
            return VALID.equals(cached(SessionStateCache.platformAdminKey(operator.platformAdminId()),
                    () -> platformAdmins.findById(operator.platformAdminId())
                            .filter(PlatformAdmin::isActive)
                            .map(admin -> VALID).orElse(REFUSED)));
        }
        if (principal instanceof PatientPrincipal patient) {
            return (PATIENT_VERSION + patient.credentialVersion())
                    .equals(cached(SessionStateCache.patientAccountKey(patient.patientAccountId()),
                            () -> patientAccounts.findById(patient.patientAccountId())
                                    .filter(PatientAccount::isActive)
                                    .map(account -> PATIENT_VERSION + account.getCredentialVersion())
                                    .orElse(REFUSED)));
        }
        return false;
    }

    /** {@code ACTIVE:}, the password version, {@code :}, the active types, comma-separated; or {@code REFUSED}. */
    private String staffState(AuthenticatedUser staff) {
        AppUser user;
        try (var scope = TenantScope.bind(staff.facilityId())) {
            user = users.findById(staff.userId()).orElse(null);
        }
        if (user == null || !user.isActive() || user.getPersonId() == null
                || !user.getPersonId().equals(staff.personId())) {
            return REFUSED;
        }
        return STAFF_ACTIVE + user.getCredentialVersion() + ":" + staffAuthority.activeStaffTypes(user.getPersonId(), staff.facilityId()).stream()
                .map(Enum::name).sorted().collect(Collectors.joining(","));
    }

    /** The cached state, or compute and cache it. The generation is read before the database. */
    private String cached(String key, Supplier<String> compute) {
        SessionStateCache.Lookup lookup = cache.lookup(key);
        if (lookup.state().isPresent()) {
            return lookup.state().get();
        }
        String state = compute.get();
        cache.putIfCurrent(key, state, lookup.generation());
        return state;
    }
}
