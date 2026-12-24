package com.carepath.security;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.carepath.domain.StaffType;

/**
 * The authenticated staff principal. A2's {@code JwtAuthenticationFilter} builds
 * it from a verified token on every request; A1 tests install it directly
 * ({@code support/TestAuthentication}). Its shape is fixed here so A2 does not
 * change it.
 *
 * <ul>
 *   <li>{@code userId}: the credential ({@code app_user.id}).</li>
 *   <li>{@code facilityId}: the clinic the credential belongs to.
 *       {@link com.carepath.tenant.TenantFilter} binds it as the tenant, so the
 *       facility scope always comes from a verified token, never from client input.</li>
 *   <li>{@code personId}: the human behind the credential (D9: every staff user
 *       has a person). Rules that compare humans rather than logins use it.</li>
 *   <li>{@code staffTypes}: every type the person holds an <strong>ACTIVE</strong>
 *       grant for in this clinic. Each becomes its own {@code ROLE_*} authority, so
 *       ADMIN implies no clinical access unless a DOCTOR grant also exists.</li>
 * </ul>
 *
 * <p>R3: the legacy single {@code role} label, {@code authority()} and the
 * three-argument constructor are gone with {@code app_user.role} (D12).
 */
public record AuthenticatedUser(Long userId,
                                Long facilityId,
                                Long personId,
                                Set<StaffType> staffTypes,
                                int credentialVersion) {

    public AuthenticatedUser {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(facilityId, "facilityId");
        Objects.requireNonNull(personId, "personId");
        if (staffTypes == null || staffTypes.isEmpty()) {
            throw new IllegalArgumentException("A staff principal holds at least one ACTIVE grant");
        }
        // Immutable, so a principal cannot change after authentication.
        staffTypes = Set.copyOf(staffTypes);
    }

    /** One authority per active grant, e.g. {@code ROLE_ADMIN}. */
    public List<String> authorities() {
        return staffTypes.stream().map(type -> "ROLE_" + type.name()).sorted().toList();
    }

    public boolean holds(StaffType type) {
        return staffTypes.contains(type);
    }
}
