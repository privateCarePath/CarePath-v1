package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.PlatformAdmin;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Platform operator accounts. Not tenant-scoped: a platform admin belongs to no facility. */
public interface PlatformAdminRepository extends JpaRepository<PlatformAdmin, Long> {

    /** By (lower-case) email. */
    Optional<PlatformAdmin> findByEmail(String email);

    /**
     * Locks the operator's row (SELECT … FOR UPDATE) so their refreshes run one at a
     * time: a replay's revocation then always sees the token the winner issued.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PlatformAdmin a WHERE a.id = :id")
    Optional<PlatformAdmin> lockById(@Param("id") Long id);
}
