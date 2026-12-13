package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.PlatformAdmin;

import org.springframework.data.jpa.repository.JpaRepository;

/** Platform operator accounts. Not tenant-scoped: a platform admin belongs to no facility. */
public interface PlatformAdminRepository extends JpaRepository<PlatformAdmin, Long> {

    /** By (lower-case) email. */
    Optional<PlatformAdmin> findByEmail(String email);
}
