package com.carepath.domain;

import com.carepath.tenant.TenantContext;
import com.carepath.tenant.TenantIsolationException;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;

/**
 * Base class for every entity that belongs to a facility, i.e. every domain
 * table except {@code Facility} itself (which <em>is</em> the tenant). It owns
 * the {@code facility_id} column and, crucially, the rules that keep it honest.
 *
 * <h2>Writes are stamped, never trusted</h2>
 * On insert, {@code facility_id} is taken from {@link TenantContext}, overriding
 * whatever value the entity currently carries. A client that puts another
 * facility's id in a request body therefore cannot smuggle a row into that
 * facility — the value it supplied is discarded. On update, an entity is not
 * allowed to change facilities.
 *
 * <h2>Reads are filtered</h2>
 * Subclasses additionally carry {@code @Filter(FILTER_NAME)} so that, once the
 * filter is enabled for the session, queries only ever see the current tenant's
 * rows. The condition each subclass uses is {@link #TENANT_FILTER_CONDITION}.
 */
// Id rule: subclasses must use @GeneratedValue, or implement Persistable / a nullable
// @Version; TenantAwareJpaRepository.save refuses non-new entities invisible to the tenant.
@MappedSuperclass
public abstract class TenantScopedEntity {

    /** Name of the Hibernate filter declared on the package (see package-info). */
    public static final String FILTER_NAME = "facilityFilter";

    /** Name of the single filter parameter carrying the current facility id. */
    public static final String FILTER_PARAM = "facilityId";

    /**
     * SQL predicate applied by the filter to tenant-scoped tables. Referenced by
     * every subclass's {@code @Filter} so the column and parameter names live in
     * exactly one place.
     */
    public static final String TENANT_FILTER_CONDITION = "facility_id = :facilityId";

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    /**
     * Stamps {@code facility_id} from the tenant context immediately before
     * insert. If a tenant is bound, its id wins unconditionally (any
     * client-supplied value is overwritten). If none is bound, the id already on
     * the entity is used — this supports unscoped provisioning/seeding — and a
     * still-missing id is a hard error rather than a {@code NOT NULL} violation
     * surfaced later.
     */
    @PrePersist
    void applyTenantOnInsert() {
        Long tenant = TenantContext.get();
        if (tenant != null) {
            this.facilityId = tenant;
        }
        if (this.facilityId == null) {
            throw new TenantIsolationException(
                    "Cannot persist " + getClass().getSimpleName()
                            + ": no facility bound in TenantContext and no facility_id set on the entity");
        }
    }

    /**
     * Defence in depth: an entity must not be re-homed to a different facility.
     * The read filter already prevents loading another tenant's row to modify
     * it; this additionally forbids changing {@code facility_id} on a row that
     * <em>is</em> ours to a foreign value while a tenant is bound.
     */
    @PreUpdate
    void guardTenantOnUpdate() {
        Long tenant = TenantContext.get();
        if (tenant != null && !tenant.equals(this.facilityId)) {
            throw new TenantIsolationException(
                    "Refusing to move " + getClass().getSimpleName() + " across facilities (context="
                            + tenant + ", entity=" + this.facilityId + ")");
        }
    }

    @PreRemove
    void guardTenantOnRemove() {
        Long tenant = TenantContext.get();
        if (tenant != null && !tenant.equals(this.facilityId)) {
            throw new TenantIsolationException(
                    "Refusing to delete " + getClass().getSimpleName() + " of another facility (context="
                            + tenant + ", entity=" + this.facilityId + ")");
        }
    }

    public Long getFacilityId() {
        return facilityId;
    }

    /**
     * Sets the owning facility. Callers should generally leave this to
     * {@link TenantContext} at persist time; it is settable only for unscoped
     * seeding/provisioning, where no tenant is bound.
     */
    public void setFacilityId(Long facilityId) {
        this.facilityId = facilityId;
    }
}
