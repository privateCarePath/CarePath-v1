package com.carepath.repository;

import java.util.List;

import com.carepath.domain.Facility;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Facilities. <strong>Unscoped</strong> (A0 carry): a facility is the tenant root,
 * and both the verification gate and the platform realm read it with no tenant
 * bound. Legacy extended {@code TenantScopedRepository}; under D5's fail-closed
 * aspect that would refuse both readers.
 */
public interface FacilityRepository extends JpaRepository<Facility, Long> {

    List<Facility> findAllByOrderByIdAsc(Pageable limit);

    List<Facility> findByVerificationStatusOrderByIdAsc(String verificationStatus, Pageable limit);
}
