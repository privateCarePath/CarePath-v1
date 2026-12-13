package com.carepath.repository;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.carepath.domain.TenantProbe;

/** Test-only scoped repository; lives in the package PersistenceConfig scans. */
public interface TenantProbeRepository extends TenantScopedRepository<TenantProbe, Long> {

    List<TenantProbe> findByLabel(String label);

    @Query("select p from TenantProbe p where p.label = :label")
    List<TenantProbe> findByLabelJpql(@Param("label") String label);
}
