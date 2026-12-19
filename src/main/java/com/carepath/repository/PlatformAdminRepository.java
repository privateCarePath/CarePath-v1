package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.PlatformAdmin;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Platform operator accounts. Not tenant-scoped: a platform admin belongs to no facility. */
public interface PlatformAdminRepository extends JpaRepository<PlatformAdmin, Long> {

    /** By (lower-case) email. */
    Optional<PlatformAdmin> findByEmail(String email);

    /**
     * Makes the operator's refreshes run one at a time, so a replay's revocation always
     * sees the token the winner issued. A transaction-scoped advisory lock, not a row lock:
     * {@code SELECT … FOR UPDATE} needs UPDATE on platform_admin, which the runtime role
     * does not hold (V2). Released at commit or rollback. Ids past the int range fold onto a shared key, which only serialises.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('platform_refresh'), CAST(:id % 2147483647 AS integer))) l",
            nativeQuery = true)
    Integer lockRefreshes(@Param("id") Long id);
}
