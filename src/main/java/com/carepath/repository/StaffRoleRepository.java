package com.carepath.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.carepath.domain.StaffRole;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Staff grants. Not tenant-scoped, because A2 reads a person's grants across
 * clinics. In exchange every method names a clinic or a person (TEN-R8), and
 * {@code StaffRoleRepositoryScopeTest} enforces that over every public method.
 *
 * <p>Extends Spring Data's bare {@link Repository} rather than
 * {@code JpaRepository} (R1), so it inherits no unscoped {@code findAll()},
 * {@code findById()} or {@code count()}.
 */
public interface StaffRoleRepository extends Repository<StaffRole, Long> {

    StaffRole save(StaffRole role);

    @Query("select r from StaffRole r where r.id = :id and r.clinicId = :clinicId")
    Optional<StaffRole> findByIdAndClinicId(@Param("id") Long id, @Param("clinicId") Long clinicId);

    @Query("select r from StaffRole r "
            + "where r.personId = :personId and r.clinicId = :clinicId and r.status = :status order by r.id")
    List<StaffRole> findByPersonAndClinicAndStatus(@Param("personId") Long personId,
                                                   @Param("clinicId") Long clinicId,
                                                   @Param("status") String status);

    @Query("select r from StaffRole r where r.personId = :personId order by r.clinicId, r.id")
    List<StaffRole> findByPersonId(@Param("personId") Long personId);

    @Query("select r from StaffRole r where r.clinicId = :clinicId and r.status = :status "
            + "order by r.createdAt, r.id")
    List<StaffRole> findByClinicAndStatusLimited(@Param("clinicId") Long clinicId,
                                                 @Param("status") String status,
                                                 Pageable limit);

    /** The clinic's active doctors whose login is active, by name. */
    @Query("select r from StaffRole r, AppUser u where r.clinicId = :clinicId and r.staffType = 'DOCTOR' "
            + "and r.status = 'ACTIVE' and u.id = r.appUserId and u.facilityId = :clinicId and u.active = true "
            + "order by u.fullName, u.id")
    List<StaffRole> findActiveDoctors(@Param("clinicId") Long clinicId, Pageable limit);

    @Query("select count(r) > 0 from StaffRole r, AppUser u where r.clinicId = :clinicId and r.appUserId = :userId "
            + "and r.staffType = 'DOCTOR' and r.status = 'ACTIVE' and u.id = r.appUserId and u.facilityId = :clinicId "
            + "and u.active = true")
    boolean isActiveDoctor(@Param("clinicId") Long clinicId, @Param("userId") Long userId);

    /** The roles these logins had and lost in the clinic. An invite cancelled before it was used was never one. */
    @Query("select r from StaffRole r where r.clinicId = :clinicId and r.appUserId in :userIds "
            + "and r.status = 'REJECTED' and r.rejectedReason <> 'invite cancelled'")
    List<StaffRole> findTakenAway(@Param("clinicId") Long clinicId, @Param("userIds") Collection<Long> userIds);

    /**
     * ACTIVE ADMIN grants in the clinic, other than {@code excludedId}, whose
     * credential is active (R10). The last-admin check counts these.
     */
    @Query("select count(r) from StaffRole r, AppUser u "
            + "where r.clinicId = :clinicId and r.staffType = 'ADMIN' and r.status = 'ACTIVE' "
            + "and r.id <> :excludedId and u.id = r.appUserId and u.facilityId = :clinicId and u.active = true")
    long countOtherActiveAdmins(@Param("clinicId") Long clinicId, @Param("excludedId") Long excludedId);

    /**
     * ACTIVE -> REJECTED (revoked) with a reason, only if still ACTIVE: a repeated
     * or concurrent revoke changes nothing.
     *
     * @return rows changed, 0 or 1
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update StaffRole r set r.status = 'REJECTED', r.rejectedReason = :reason "
            + "where r.id = :id and r.clinicId = :clinicId and r.status = 'ACTIVE'")
    int revokeActive(@Param("id") Long id, @Param("clinicId") Long clinicId, @Param("reason") String reason);

    /** Accepting an invite: the user's PENDING grants in that clinic become ACTIVE (AUTH-R15). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update StaffRole r set r.status = 'ACTIVE' "
            + "where r.appUserId = :appUserId and r.clinicId = :clinicId and r.status = 'PENDING'")
    int activatePending(@Param("appUserId") Long appUserId, @Param("clinicId") Long clinicId);

    /** Cancelling an invite: PENDING -> REJECTED, only if still PENDING. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update StaffRole r set r.status = 'REJECTED', r.rejectedReason = 'invite cancelled' "
            + "where r.id = :id and r.clinicId = :clinicId and r.status = 'PENDING'")
    int cancelPending(@Param("id") Long id, @Param("clinicId") Long clinicId);
}
