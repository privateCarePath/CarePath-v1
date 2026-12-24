package com.carepath.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.carepath.domain.AppUser;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Staff credentials. Tenant-scoped: every query is filtered to the bound facility,
 * and a call with no tenant bound is refused (D5). A2 binds the tenant around the
 * login lookup with {@code TenantScope.bind(facilityId)} (A0 carry).
 */
public interface AppUserRepository extends TenantScopedRepository<AppUser, Long> {

    /** The credential with this (lower-case) email in the bound facility. */
    Optional<AppUser> findByEmail(String email);

    /** The credential, locked until the transaction ends: password changes of one login run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> lockById(@Param("id") Long id);
}
