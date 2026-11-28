package com.carepath.tenant;

/**
 * Binds a tenant for a block of code and restores whatever was bound before.
 *
 * <p>{@link TenantContext#clear()} on close would wipe an outer binding when
 * scopes nest (a provisioning routine calling another, a test fixture inside a
 * request-style scope). This saves the previous value on {@link #bind(Long)} and
 * puts it back on {@link #close()}; if nothing was bound before, it clears.
 *
 * <p>Rule for every phase: code that binds a tenant outside {@link TenantFilter}
 * (acceptInvite, refreshStaff, provisioning, seeding) must use
 * {@code try (var s = TenantScope.bind(id)) { ... }}.
 */
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class TenantScope implements AutoCloseable {

    private final Long previous;

    private TenantScope(Long previous) {
        this.previous = previous;
    }

    /** Binds {@code facilityId} (null is rejected, as by {@link TenantContext#set}). */
    public static TenantScope bind(Long facilityId) {
        Long previous = TenantContext.get();
        // Switching tenants inside one persistence context would leave the first
        // tenant's entities in the session cache (served by em.find) and its
        // filter parameter on the session.
        if (previous != null && facilityId != null && !previous.equals(facilityId)
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new TenantIsolationException("Refusing to switch tenant from " + previous + " to "
                    + facilityId + " inside an active transaction");
        }
        TenantContext.set(facilityId);
        return new TenantScope(previous);
    }

    @Override
    public void close() {
        if (previous == null) {
            TenantContext.clear();
        } else {
            TenantContext.set(previous);
        }
    }
}
