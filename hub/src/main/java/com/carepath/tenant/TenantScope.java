package com.carepath.tenant;

import org.springframework.transaction.support.TransactionSynchronizationManager;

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
public final class TenantScope implements AutoCloseable {

    private final Long previous;
    private final Long bound;

    private TenantScope(Long previous, Long bound) {
        this.previous = previous;
        this.bound = bound;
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
        return new TenantScope(previous, facilityId);
    }

    /**
     * Restores the previous binding. If the context no longer holds this scope's
     * facility, scopes were closed out of order (an inner one is still open, or
     * something set the context directly): the context is cleared, failing closed,
     * and the bug is reported (A0 carry).
     */
    @Override
    public void close() {
        if (!java.util.Objects.equals(TenantContext.get(), bound)) {
            TenantContext.clear();
            throw new TenantIsolationException("TenantScope closed out of order");
        }
        if (previous == null) {
            TenantContext.clear();
        } else {
            TenantContext.set(previous);
        }
    }
}
