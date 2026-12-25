package com.carepath.repository;

import java.util.Optional;

import com.carepath.licence.DoctorLicence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Licence requests. Not tenant-scoped, so it extends the bare {@link Repository} and inherits no unscoped
 * reads: a staff query names the caller's login, and the rest are the operator's.
 */
public interface DoctorLicenceRepository extends Repository<DoctorLicence, Long> {

    DoctorLicence saveAndFlush(DoctorLicence licence);

    /** Where this login stands: its newest request that wasn't replaced. */
    @Query("select l from DoctorLicence l where l.appUserId = :appUserId and l.state <> 'REPLACED' "
            + "order by l.id desc limit 1")
    Optional<DoctorLicence> findLatest(@Param("appUserId") long appUserId);
}
