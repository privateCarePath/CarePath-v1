package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.carepath.domain.Facility;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Facilities. <strong>Unscoped</strong> (A0 carry): a facility is the tenant root,
 * and both the verification gate and the platform realm read it with no tenant
 * bound. Legacy extended {@code TenantScopedRepository}; under D5's fail-closed
 * aspect that would refuse both readers.
 */
public interface FacilityRepository extends JpaRepository<Facility, Long> {

    List<Facility> findAllByOrderByIdAsc(Pageable limit);

    List<Facility> findByVerificationStatusOrderByIdAsc(String verificationStatus, Pageable limit);

    // Public facility search (A2): VERIFIED facilities only, at most 20.
    List<Facility> findTop20ByVerificationStatusAndNameContainingIgnoreCaseOrderByNameAsc(String verificationStatus,
                                                                                          String name);

    List<Facility> findTop20ByVerificationStatusAndAddressContainingIgnoreCaseOrderByNameAsc(String verificationStatus,
                                                                                             String address);

    List<Facility> findByVerificationStatusAndLatBetweenAndLngBetween(String verificationStatus, double minLat,
                                                                      double maxLat, double minLng, double maxLng);

    /**
     * Moves a facility to {@code to} only if it is currently in one of {@code from}
     * (STF-R11). The precondition and the write are one statement: a concurrent
     * decision either lands first, so this re-checks its committed row and matches
     * nothing, or waits on this one's row lock and then does the same.
     *
     * @return rows changed: 1, or 0 if the facility is missing or not in {@code from}
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Facility f set f.verificationStatus = :to, f.verifiedAt = :at, f.verifiedBy = :by, "
            + "f.rejectionReason = :rejectionReason "
            + "where f.id = :id and f.verificationStatus in :from")
    int transition(@Param("id") Long id,
                   @Param("from") Collection<String> from,
                   @Param("to") String to,
                   @Param("at") OffsetDateTime at,
                   @Param("by") Long platformAdminId,
                   @Param("rejectionReason") String rejectionReason);

    /**
     * Locks the facility row for the rest of the transaction ({@code SELECT … FOR
     * UPDATE}). Staff revokes in one facility serialise on it, so the last-admin
     * check cannot be raced (STF-R5).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Facility f where f.id = :id")
    Optional<Facility> lockById(@Param("id") Long id);

    /**
     * Each facility's first-admin status as {@code [facility_id, status]}: the oldest
     * ADMIN grant's credential is JOINED when active, else INVITED while it has an
     * open unexpired invite, else INVITE_EXPIRED; no ADMIN grant is NONE.
     */
    @Query(value = """
            SELECT f.id,
                   CASE WHEN g.id IS NULL THEN 'NONE'
                        WHEN u.active THEN 'JOINED'
                        WHEN EXISTS (SELECT 1 FROM invite_token t
                                     WHERE t.user_id = u.id AND t.used_at IS NULL
                                       AND t.superseded_at IS NULL AND t.expires_at > now()) THEN 'INVITED'
                        ELSE 'INVITE_EXPIRED' END
              FROM facility f
              LEFT JOIN LATERAL (SELECT r.id, r.app_user_id FROM staff_role r
                                  WHERE r.clinic_id = f.id AND r.staff_type = 'ADMIN'
                                  ORDER BY r.id LIMIT 1) g ON true
              LEFT JOIN app_user u ON u.id = g.app_user_id
             WHERE f.id IN (:ids)
            """, nativeQuery = true)
    List<Object[]> firstAdminStatuses(@Param("ids") Collection<Long> ids);

    /**
     * The facility's first admin (its oldest ADMIN grant's credential) as one row
     * {@code [app_user_id, full_name, email, active, invite_expires_at]}; the invite
     * column is the newest unused, unsuperseded invite's expiry, or null.
     */
    @Query(value = """
            SELECT u.id, u.full_name, u.email, u.active,
                   (SELECT t.expires_at FROM invite_token t
                     WHERE t.user_id = u.id AND t.used_at IS NULL AND t.superseded_at IS NULL
                     ORDER BY t.id DESC LIMIT 1)
              FROM staff_role r
              JOIN app_user u ON u.id = r.app_user_id
             WHERE r.clinic_id = :facilityId AND r.staff_type = 'ADMIN'
             ORDER BY r.id
             LIMIT 1
            """, nativeQuery = true)
    List<Object[]> firstAdmin(@Param("facilityId") long facilityId);

    /**
     * The live clinic (PENDING, VERIFIED or SUSPENDED) holding a licence, as one row
     * {@code [id, name, verification_status]}. Compared through
     * {@code carepath_license_key}, the same key the V8 unique index uses.
     */
    @Query(value = """
            SELECT id, name, verification_status
              FROM facility
             WHERE license_key = carepath_license_key(:licence)
               AND verification_status IN ('PENDING', 'VERIFIED', 'SUSPENDED')
             ORDER BY id
             LIMIT 1
            """, nativeQuery = true)
    List<Object[]> findLiveByLicenceKeyOf(@Param("licence") String licence);
}
