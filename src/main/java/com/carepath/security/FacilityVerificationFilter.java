package com.carepath.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.domain.Facility;
import com.carepath.repository.FacilityRepository;
import com.carepath.tenant.TenantContext;
import com.carepath.web.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The request-path half of the facility verification gate (TEN-R6, TEN-R9),
 * ported from legacy.
 *
 * <p>Login (A2) refuses to issue a token for a facility that is not VERIFIED. This
 * filter does not trust that to be the only path to a token. It runs on
 * <strong>every authenticated staff request</strong> and re-reads the
 * <em>current</em> {@code verification_status} of the facility the token names,
 * by primary key, with no cache. A token minted a second before a suspension is
 * refused on its very next use.
 *
 * <h2>Ordering</h2>
 * Registered in {@code TenantConfig} at -98, right after
 * {@link com.carepath.tenant.TenantFilter} (-99), which is right after the
 * security chain. It reads the facility the tenant filter just bound.
 *
 * <h2>A PENDING clinic</h2>
 * Its admins may make the setup calls in {@link PendingClinicSetup} (disadvantage #4),
 * so the owner can invite the team while the platform reviews the clinic. Every other
 * request, and every request by anyone else, gets the same refusal as before.
 *
 * <h2>No tenant, no check</h2>
 * With no facility bound (public endpoints, the patient portal, the platform
 * realm, the liveness check) it does nothing: {@code TenantFilter} never binds a
 * tenant on portal or platform paths, so legacy needs no path allowlist (R5).
 *
 * <p>{@link FacilityRepository} is unscoped (the facility is the tenant root), so
 * this read works whatever the fail-closed tenant aspect would say.
 */
public class FacilityVerificationFilter extends OncePerRequestFilter {

    static final String CODE = "FACILITY_NOT_VERIFIED";

    private final FacilityRepository facilities;
    private final ObjectMapper objectMapper;

    public FacilityVerificationFilter(FacilityRepository facilities, ObjectMapper objectMapper) {
        this.facilities = facilities;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Long facilityId = TenantContext.get();
        if (facilityId == null) {
            filterChain.doFilter(request, response);
            return;
        }
        Facility facility = facilities.findById(facilityId).orElse(null);
        boolean admitted = facility != null && (facility.isVerified()
                || facility.isPending() && PendingClinicSetup.allows(request) && callerIsAdmin());
        if (!admitted) {
            reject(response);
            return;
        }
        filterChain.doFilter(request, response);
    }

    /** A PENDING clinic opens its setup calls to its admins only (disadvantage #4). */
    private static boolean callerIsAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponse body = ErrorResponse.withCode(
                HttpStatus.FORBIDDEN.value(),
                HttpStatus.FORBIDDEN.getReasonPhrase(),
                "This facility has not yet been verified. Please wait for review to complete before signing in.",
                CODE);
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
