package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.IdentityVerification;

import org.springframework.data.repository.Repository;

/**
 * Insert and read only: no delete, no update, no bulk methods (D17). Not
 * tenant-scoped, like {@code person}.
 */
public interface IdentityVerificationRepository extends Repository<IdentityVerification, Long> {

    IdentityVerification save(IdentityVerification row);

    /** The person's newest check; a person is verified while it is VERIFIED. */
    Optional<IdentityVerification> findFirstByPersonIdOrderByCreatedAtDescIdDesc(Long personId);

    /** The person's newest check at one clinic. */
    Optional<IdentityVerification> findFirstByPersonIdAndFacilityIdOrderByCreatedAtDescIdDesc(
            Long personId, Long facilityId);
}
