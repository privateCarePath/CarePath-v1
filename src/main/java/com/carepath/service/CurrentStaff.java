package com.carepath.service;

import com.carepath.security.AuthenticatedUser;
import com.carepath.tenant.TenantContext;
import com.carepath.tenant.TenantIsolationException;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** The calling staff member and their clinic, from the verified principal and the bound tenant. */
public final class CurrentStaff {

    private CurrentStaff() {
    }

    /** The bound clinic. TenantFilter binds it from the principal; none bound is a wiring error. */
    public static long clinicId() {
        Long clinicId = TenantContext.get();
        if (clinicId == null) {
            throw new TenantIsolationException("No clinic is bound to the current request");
        }
        return clinicId;
    }

    public static AuthenticatedUser caller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new IllegalStateException("No authenticated staff member is bound to the current request");
    }
}
