package com.carepath.repository;

import java.util.List;

import com.carepath.domain.TenantProbe;

/** Test-only scoped repository; lives in the package PersistenceConfig scans. */
public interface TenantProbeRepository extends TenantScopedRepository<TenantProbe, Long> {

    List<TenantProbe> findByLabel(String label);
}
