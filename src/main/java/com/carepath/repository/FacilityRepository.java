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
}
