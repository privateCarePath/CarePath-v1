package com.carepath.security;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The authenticated staff principal, reconstructed from a verified JWT on every
 * request. It carries exactly the token's trusted claims: the credential
 * ({@code userId}), the clinic it belongs to, the human behind it
 * ({@code personId}), and every staff type that human currently holds an
 * <strong>ACTIVE</strong> grant for there.
 *
 * <p>This is the single source of "who is asking" for the request. It is set as
 * the Spring Security {@code Authentication} principal by
 * {@link JwtAuthenticationFilter}, and its {@code facilityId} is what
 * {@link com.carepath.tenant.TenantFilter} binds as the tenant — so the facility
 * scope always comes from a verified token, never from client-supplied input.
 *
 * <h2>Why a set of types, not one role</h2>
 * One person can hold several authorities in one clinic — most commonly an
 * administrator who also treats patients. Those are separate grants precisely so
 * that ADMIN can imply <em>no</em> clinical access; collapsing them back into a
 * single "highest" role at token time would undo that. Every type in
 * {@link #staffTypes} becomes its own {@code ROLE_*} authority, so
 * {@code hasRole('DOCTOR')} passes for that person's clinical work while an
 * ADMIN-only colleague is refused.
 *
 * <p>{@link #role} is the single legacy claim, kept so pre-existing tokens and
 * profile responses keep working. It is a <em>label</em>: authorization reads
 * {@link #staffTypes}.
 *
 * <h2>{@code personId}</h2>
 * Nullable — a token minted before the person identity core existed carries no
 * such claim. Rules that compare humans rather than logins (a doctor may not
 * record a visit about themselves; {@code /api/v1/me/profile} serves only the
 * caller's own person) require it and refuse to act when it is absent, rather
 * than guessing.
 */
public record AuthenticatedUser(Long userId,
                                Long facilityId,
                                String role,
                                Long personId,
                                Set<String> staffTypes) {

    public AuthenticatedUser {
        // A token with no explicit type list is a legacy single-role token: its
        // one role is its one authority. Copied into an immutable set so a
        // principal cannot be mutated after authentication.
        if (staffTypes == null || staffTypes.isEmpty()) {
            staffTypes = role == null ? Set.of() : Set.of(role);
        } else {
            staffTypes = Set.copyOf(new LinkedHashSet<>(staffTypes));
        }
    }

    /** A legacy single-role principal (no person, one authority). */
    public AuthenticatedUser(Long userId, Long facilityId, String role) {
        this(userId, facilityId, role, null, null);
    }

    /** The Spring Security authority for this user's primary role, e.g. {@code ROLE_ADMIN}. */
    public String authority() {
        return "ROLE_" + role;
    }

    /** One authority per active grant — what the security filter actually installs. */
    public List<String> authorities() {
        return staffTypes.stream().map(type -> "ROLE_" + type).toList();
    }
}
