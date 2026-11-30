package com.carepath.repository;

import com.carepath.domain.Department;

/** Departments of the bound facility. Tenant-scoped. */
public interface DepartmentRepository extends TenantScopedRepository<Department, Long> {
}
