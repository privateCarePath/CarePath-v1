package com.carepath.repository;

import com.carepath.visit.Visit;

/**
 * Visits of the bound clinic. Tenant-scoped: another clinic's visit is not found
 * (a 404, never a 403). There is no update or delete: the rows are append-only.
 */
public interface VisitRepository extends TenantScopedRepository<Visit, Long> {
}
