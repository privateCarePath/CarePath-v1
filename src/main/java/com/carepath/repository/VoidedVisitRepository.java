package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.visit.VoidedVisit;

/** Voids of the bound clinic's visits. Tenant-scoped and append-only. */
public interface VoidedVisitRepository extends TenantScopedRepository<VoidedVisit, Long> {

    boolean existsByVisitId(Long visitId);

    List<VoidedVisit> findByVisitIdIn(Collection<Long> visitIds);
}
