package com.carepath.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.carepath.domain.AppUser;
import org.springframework.data.domain.Pageable;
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

    /** The person's credential in the bound facility: they have one per clinic. */
    Optional<AppUser> findFirstByPersonIdOrderById(Long personId);

    /** Those who once joined the bound facility and hold or await no role there now, by name (STP-10). */
    @Query("select u from AppUser u where u.passwordHash is not null and not exists (select 1 from StaffRole r "
            + "where r.appUserId = u.id and r.clinicId = u.facilityId and r.status in ('ACTIVE', 'PENDING')) "
            + "order by u.fullName, u.id")
    List<AppUser> findFormer(Pageable limit);

    /** The credential, locked until the transaction ends: password changes of one login run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> lockById(@Param("id") Long id);
}
