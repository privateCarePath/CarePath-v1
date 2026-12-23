package com.carepath.service;

import com.carepath.cache.SessionStateCache;

import org.springframework.stereotype.Component;

/**
 * Invalidates a subject's cached session state. Inside a transaction the eviction
 * waits for the commit (and a rollback evicts nothing); outside one it is
 * immediate.
 *
 * <p><strong>Change from legacy:</strong> legacy evicted from a JPA entity
 * listener. A1 changes grants and credentials with conditional JPQL updates, which
 * never fire entity listeners, so every write that removes authority calls this
 * explicitly. Each such write path has an IT showing the old token is refused on
 * the next request.
 */
@Component
public class SessionStates {

    private final SessionStateCache cache;

    public SessionStates(SessionStateCache cache) {
        this.cache = cache;
    }

    public void evictStaffAfterCommit(long userId) {
        cache.evict(SessionStateCache.staffKey(userId));
    }

    public void evictPlatformAdminAfterCommit(long platformAdminId) {
        cache.evict(SessionStateCache.platformAdminKey(platformAdminId));
    }

    public void evictPatientAfterCommit(long patientAccountId) {
        cache.evict(SessionStateCache.patientAccountKey(patientAccountId));
    }
}
