package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.AppUser;

/**
 * Staff credentials. Tenant-scoped: every query is filtered to the bound facility,
 * and a call with no tenant bound is refused (D5). A2 binds the tenant around the
 * login lookup with {@code TenantScope.bind(facilityId)} (A0 carry).
 */
public interface AppUserRepository extends TenantScopedRepository<AppUser, Long> {

    /** The credential with this (lower-case) email in the bound facility. */
    Optional<AppUser> findByEmail(String email);
}
