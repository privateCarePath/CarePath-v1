package com.carepath.repository;

import com.carepath.allergy.AllergyEntryEnd;

/** What ended the bound clinic's allergy entries. Tenant-scoped and append-only. */
public interface AllergyEntryEndRepository extends TenantScopedRepository<AllergyEntryEnd, Long> {
}
