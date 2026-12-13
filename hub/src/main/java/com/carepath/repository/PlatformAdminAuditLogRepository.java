package com.carepath.repository;

import java.util.List;

import com.carepath.domain.PlatformAdminAuditLog;

import org.springframework.data.jpa.repository.JpaRepository;

/** Append-only platform audit trail. Not tenant-scoped. */
public interface PlatformAdminAuditLogRepository extends JpaRepository<PlatformAdminAuditLog, Long> {

    List<PlatformAdminAuditLog> findByFacilityIdOrderByCreatedAtDescIdDesc(Long facilityId);
}
