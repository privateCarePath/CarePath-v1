package com.carepath.tenant;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.security.AuthenticatedUser;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Establishes the tenant for the duration of a request and tears it down again
 * afterwards.
 *
 * <p>The facility id comes from the <strong>verified JWT</strong>: this filter
 * runs after Spring Security's chain (which authenticates the bearer token and
 * sets the {@link AuthenticatedUser} principal), and it binds the tenant to that
 * principal's {@code facilityId}. The facility scope is therefore always derived
 * from a signed token claim — never from client-controlled input such as a
 * request header, which would be trivially spoofable.
 *
 * <p>Whatever the source, the tenant is bound in a {@code try} and cleared in a
 * {@code finally} so it can never leak onto the next request served by this
 * (pooled) thread — see {@link TenantContext}.
 *
 * <h2>Authenticated vs anonymous</h2>
 * A request with no authenticated {@code AuthenticatedUser} — the public
 * endpoints (register, login, accept-invite, facility search), the liveness
 * check, and the static frontend — binds no tenant and proceeds
 * <em>unscoped</em>. Those endpoints either touch no tenant data or establish
 * their own facility scope explicitly. Spring Security, not this filter, is what
 * refuses unauthenticated access to protected endpoints; by the time such an
 * endpoint runs, a verified token — and therefore a facility — is always present.
 */
public class TenantFilter extends OncePerRequestFilter {

    /**
     * Never bind a tenant for patient portal or platform-admin requests.
     *
     * <p>A portal request spans facilities (an account may be linked at
     * several) and must never populate {@link TenantContext} — its visibility
     * is resolved from account links, not from a facility scope. A platform-admin
     * request is not scoped to any facility at all — see
     * {@link com.carepath.security.PlatformAdminPrincipal}. Neither token carries
     * a facility to bind. This is belt-and-braces in both cases: neither
     * principal is an {@link AuthenticatedUser}, so no facility would be derived
     * even if this ran.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path != null && (path.startsWith("/api/v1/portal/") || path.startsWith("/api/v1/platform/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            Long facilityId = currentFacilityId();
            if (facilityId != null) {
                TenantContext.set(facilityId);
            }
            filterChain.doFilter(request, response);
        } finally {
            // Mandatory: release the tenant so it cannot bleed into the next
            // request that reuses this thread. Runs even if the chain throws.
            TenantContext.clear();
        }
    }

    /**
     * @return the facility id from the authenticated principal, or {@code null}
     *         if the request carries no {@link AuthenticatedUser} (i.e. it is
     *         anonymous / public).
     */
    private Long currentFacilityId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.facilityId();
        }
        return null;
    }
}
