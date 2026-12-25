package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.domain.PlatformAdminAuditLog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Append-only platform audit trail. Not tenant-scoped. */
public interface PlatformAdminAuditLogRepository extends JpaRepository<PlatformAdminAuditLog, Long> {

    /** The decisions on the clinic itself, without those on its doctors' licences. */
    @Query("select l from PlatformAdminAuditLog l where l.facilityId = :facilityId and l.doctorLicenceId is null "
            + "order by l.createdAt desc, l.id desc")
    List<PlatformAdminAuditLog> findClinicDecisions(@Param("facilityId") long facilityId);

    /** The decisions on these licence requests. */
    @Query("select l from PlatformAdminAuditLog l where l.doctorLicenceId in :licenceIds "
            + "order by l.createdAt desc, l.id desc")
    List<PlatformAdminAuditLog> findLicenceDecisions(@Param("licenceIds") Collection<Long> licenceIds);
}
