package com.carepath.security;

import java.util.List;
import java.util.Objects;

/**
 * The platform-admin principal (R2). A2's platform JWT filter builds it on the
 * {@code /api/v1/platform/**} chain; A1 tests install it directly.
 *
 * <p>Deliberately not an {@link AuthenticatedUser}: a platform admin belongs to no
 * facility, so {@link com.carepath.tenant.TenantFilter} binds no tenant and the
 * facility verification gate does not apply. The id is what audit rows and
 * {@code facility.verified_by} record.
 */
public record PlatformAdminPrincipal(Long platformAdminId) {

    public static final String ROLE = "PLATFORM_ADMIN";

    public PlatformAdminPrincipal {
        Objects.requireNonNull(platformAdminId, "platformAdminId");
    }

    public List<String> authorities() {
        return List.of("ROLE_" + ROLE);
    }
}
