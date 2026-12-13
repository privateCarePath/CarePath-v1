package com.carepath.tenant;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.hibernate.Filter;
import org.hibernate.Session;
import org.hibernate.internal.FilterImpl;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Enables the Hibernate {@code facilityFilter} for the duration of every
 * tenant-scoped repository call, using the facility bound in
 * {@link TenantContext}. This is what turns the {@code @Filter} annotations on
 * the entities into an actual, always-on {@code WHERE facility_id = ?} on reads.
 *
 * <h2>Why a transaction is opened here</h2>
 * A Hibernate filter is enabled on a {@link Session}, and it must be the very
 * same session the repository query then runs on. This advice runs
 * <em>outside</em> Spring Data's own per-call transaction, so it wraps the call
 * in a {@link TransactionTemplate}: that binds a session to the thread, we
 * enable the filter on it, and the repository call — propagation {@code
 * REQUIRED} — joins that same transaction and session. It works whether or not a
 * transaction already exists (if one does, we simply join it and enable the
 * filter on its session).
 *
 * <h2>No tenant, no query (fail-closed, D5)</h2>
 * When no facility is bound, the call is refused with a
 * {@link TenantIsolationException} naming the repository method; it never
 * proceeds unfiltered. Legacy let such calls through unscoped, which meant a
 * request that lost its tenant silently saw every facility's rows. Code that
 * legitimately runs outside {@link TenantFilter} (invite acceptance, staff
 * refresh, provisioning, seeding) must bind explicitly with
 * {@code try (var s = TenantScope.bind(id))}.
 *
 * <p>Note this deliberately does not attempt to make {@code EntityManager#find}
 * honour the filter — Hibernate never applies filters to primary-key loads.
 * {@link com.carepath.repository.TenantAwareJpaRepository} handles that by
 * routing {@code findById} through a (filtered) criteria query instead.
 */
@Aspect
@Component
public class TenantFilterAspect {

    @PersistenceContext
    private EntityManager entityManager;

    private static final Object TX_TENANT_KEY = new Object();

    private final TransactionTemplate transactionTemplate;

    public TenantFilterAspect(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Around("this(com.carepath.repository.TenantScopedRepository)")
    public Object enableTenantFilter(ProceedingJoinPoint joinPoint) throws Throwable {
        Long facilityId = TenantContext.get();
        if (facilityId == null) {
            throw new TenantIsolationException(
                    "No tenant bound for " + joinPoint.getSignature().toShortString());
        }

        // Capture the outcome of proceed() so it can be rethrown after the
        // transaction callback returns (the callback cannot itself throw a
        // checked Throwable). On failure the transaction is rolled back.
        Object[] result = new Object[1];
        Throwable[] thrown = new Throwable[1];

        transactionTemplate.executeWithoutResult(status -> {
            // One persistence context serves one tenant: the first scoped call in a
            // transaction pins its facility; a later call for a different facility
            // (sequential bind/close/bind, or a raw TenantContext.set) is refused,
            // because the first tenant's entities are still in the session cache.
            Object pinned = TransactionSynchronizationManager.getResource(TX_TENANT_KEY);
            if (pinned == null) {
                TransactionSynchronizationManager.bindResource(TX_TENANT_KEY, facilityId);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        TransactionSynchronizationManager.unbindResourceIfPossible(TX_TENANT_KEY);
                    }
                });
            } else if (!pinned.equals(facilityId)) {
                throw new TenantIsolationException("Refusing scoped call for facility " + facilityId
                        + " in a transaction already bound to facility " + pinned);
            }
            Session session = entityManager.unwrap(Session.class);
            // Capture the filter state before touching it: the session may be a
            // longer-lived transaction whose outer scope already enabled the filter.
            // The previous value is read before enableFilter, which returns (and
            // mutates) the same Filter instance when it is already enabled.
            Filter existing = session.getEnabledFilter(TenantScopedEntity.FILTER_NAME);
            Object previous = existing == null ? null
                    : ((FilterImpl) existing).getParameter(TenantScopedEntity.FILTER_PARAM);
            session.enableFilter(TenantScopedEntity.FILTER_NAME)
                    .setParameter(TenantScopedEntity.FILTER_PARAM, facilityId);
            try {
                result[0] = joinPoint.proceed();
            } catch (Throwable ex) {
                thrown[0] = ex;
                status.setRollbackOnly();
            } finally {
                if (previous != null) {
                    session.enableFilter(TenantScopedEntity.FILTER_NAME)
                            .setParameter(TenantScopedEntity.FILTER_PARAM, previous);
                } else {
                    session.disableFilter(TenantScopedEntity.FILTER_NAME);
                }
            }
        });

        if (thrown[0] != null) {
            throw thrown[0];
        }
        return result[0];
    }
}
