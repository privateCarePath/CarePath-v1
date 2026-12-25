package com.carepath.repository;

import java.util.Optional;

import com.carepath.licence.DoctorLicence;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

    @Query("select count(l) > 0 from DoctorLicence l where l.appUserId = :appUserId and l.state = 'VERIFIED'")
    boolean isVerified(@Param("appUserId") long appUserId);

    /** The login's waiting or verified request, locked until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from DoctorLicence l where l.appUserId = :appUserId and l.state in ('PENDING', 'VERIFIED')")
    Optional<DoctorLicence> lockOpen(@Param("appUserId") long appUserId);

    /** Whether the request is for this licence, however the number is spelled: the database's own rule (V8). */
    @Query(value = "select exists (select 1 from doctor_licence where id = :id and syndicate = :syndicate "
            + "and number_key = carepath_license_key(:number))", nativeQuery = true)
    boolean isSameLicence(@Param("id") long id, @Param("syndicate") String syndicate, @Param("number") String number);

    /** The doctor sent another number while this one waited (LIC-8). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DoctorLicence l set l.state = 'REPLACED' where l.id = :id and l.state = 'PENDING'")
    int replace(@Param("id") long id);
}
