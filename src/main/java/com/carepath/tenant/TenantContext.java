package com.carepath.tenant;

/**
 * Holds the {@code facility_id} of the tenant that owns the current thread of
 * execution.
 *
 * <p>This is the single source of truth for "who is asking" throughout the
 * persistence layer: the Hibernate tenant filter reads it to scope every query,
 * and {@link com.carepath.domain.TenantScopedEntity} reads it to stamp
 * {@code facility_id} on every insert. It is the most safety-critical piece of
 * state in the system — a stale or leaked value here means one facility can see
 * another facility's medical records.
 *
 * <p><strong>Clearing is mandatory.</strong> The value lives in a
 * {@link ThreadLocal}, and the threads that serve requests come from a reused
 * pool. A tenant id left behind on a thread would silently become the tenant of
 * whichever request lands on that thread next — a cross-facility data leak.
 * Every code path that calls {@link #set(Long)} must call {@link #clear()} in a
 * {@code finally} block (see {@link TenantFilter}).
 */
public final class TenantContext {

    private static final ThreadLocal<Long> CURRENT_FACILITY_ID = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * Binds the current thread to the given facility. A {@code null} value is
     * rejected rather than silently clearing the context, so that "no tenant"
     * can only ever be expressed by {@link #clear()} — never by accident.
     */
    public static void set(Long facilityId) {
        if (facilityId == null) {
            throw new IllegalArgumentException("facilityId must not be null; use clear() to unset the tenant");
        }
        CURRENT_FACILITY_ID.set(facilityId);
    }

    /**
     * Returns the facility bound to the current thread, or {@code null} if none
     * is bound. A {@code null} result means "unscoped" (e.g. startup, background
     * seeding, or a request that carried no tenant) — callers that require a
     * tenant must treat {@code null} as an error.
     */
    public static Long get() {
        return CURRENT_FACILITY_ID.get();
    }

    /** @return {@code true} if a tenant is bound to the current thread. */
    public static boolean isSet() {
        return CURRENT_FACILITY_ID.get() != null;
    }

    /**
     * Unbinds the current thread from any facility. Uses
     * {@link ThreadLocal#remove()} (not {@code set(null)}) so no entry is left
     * behind on the pooled thread's {@code ThreadLocalMap}.
     */
    public static void clear() {
        CURRENT_FACILITY_ID.remove();
    }
}
