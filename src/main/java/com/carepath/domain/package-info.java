/**
 * JPA entities for the domain model (facility, department, app_user, patient,
 * visit, access_log), mapped one-to-one against
 * {@code db/migration/V1__initial_schema.sql}. Hibernate runs in {@code validate}
 * mode, so these mappings can never create or alter the schema — they can only
 * match it.
 *
 * <h2>Tenant isolation</h2>
 * This package declares the {@code facilityFilter} Hibernate filter once, here,
 * and applies it to every tenant-scoped entity via {@code @Filter}. The filter
 * takes a single {@code facilityId} parameter; it is enabled per session — with
 * the value from {@link com.carepath.tenant.TenantContext} — by
 * {@link com.carepath.tenant.TenantFilterAspect}. When enabled, every query for
 * a scoped entity is rewritten to include {@code facility_id = :facilityId}, so
 * a session bound to facility A can never load facility B's rows.
 */
@FilterDef(
        name = TenantScopedEntity.FILTER_NAME,
        parameters = @ParamDef(name = TenantScopedEntity.FILTER_PARAM, type = Long.class)
)
package com.carepath.domain;

import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
