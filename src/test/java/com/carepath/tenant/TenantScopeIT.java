package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.domain.TenantProbe;
import com.carepath.domain.TenantScopedEntity;
import com.carepath.repository.TenantProbeRepository;
import com.carepath.support.IntegrationTest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.hibernate.Session;
import org.hibernate.internal.FilterImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Tenant switching and filter-state restoration inside one persistence context. */
class TenantScopeIT extends IntegrationTest {

    @Autowired
    private TenantProbeRepository probes;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager txManager;
    @PersistenceContext
    private EntityManager em;

    private long facilityA;
    private long facilityB;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        jdbc.execute("TRUNCATE tenant_probe, facility RESTART IDENTITY CASCADE");
        facilityA = jdbc.queryForObject(
                "INSERT INTO facility (type, name) VALUES ('CLINIC', 'A') RETURNING id", Long.class);
        facilityB = jdbc.queryForObject(
                "INSERT INTO facility (type, name) VALUES ('CLINIC', 'B') RETURNING id", Long.class);
        try (var s = TenantScope.bind(facilityA)) {
            probes.save(probe("a"));
        }
        try (var s = TenantScope.bind(facilityB)) {
            probes.save(probe("b"));
        }
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void switchingTenantInsideTransactionIsRefused() {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            TenantContext.set(facilityA);
            assertThatThrownBy(() -> TenantScope.bind(facilityB)).isInstanceOf(TenantIsolationException.class);
            assertThat(TenantContext.get()).isEqualTo(facilityA);
            // Same id is fine.
            try (var s = TenantScope.bind(facilityA)) {
                assertThat(TenantContext.get()).isEqualTo(facilityA);
            }
            assertThat(TenantContext.get()).isEqualTo(facilityA);
        });
    }

    @Test
    void sequentialTenantSwitchInsideTransactionIsRefused() {
        // The refusal marks the surrounding transaction rollback-only: it cannot commit.
        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status -> {
            try (var s = TenantScope.bind(facilityA)) {
                assertThat(probes.findAll()).hasSize(1);
            }
            try (var s = TenantScope.bind(facilityB)) {
                assertThatThrownBy(() -> probes.findAll()).isInstanceOf(TenantIsolationException.class);
            }
            // Same for a raw set, no scope involved.
            TenantContext.set(facilityB);
            assertThatThrownBy(() -> probes.count()).isInstanceOf(TenantIsolationException.class);
            TenantContext.clear();
        })).isInstanceOf(org.springframework.transaction.UnexpectedRollbackException.class);
    }

    @Test
    void separateTransactionsWithDifferentTenantsOnSameThreadWork() {
        var tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> {
            try (var s = TenantScope.bind(facilityA)) {
                assertThat(probes.findAll()).extracting(TenantProbe::getLabel).containsExactly("a");
            }
        });
        tx.executeWithoutResult(status -> {
            try (var s = TenantScope.bind(facilityB)) {
                assertThat(probes.findAll()).extracting(TenantProbe::getLabel).containsExactly("b");
            }
        });
        // Non-transactional calls too (each is its own transaction).
        try (var s = TenantScope.bind(facilityA)) {
            assertThat(probes.count()).isEqualTo(1);
        }
        try (var s = TenantScope.bind(facilityB)) {
            assertThat(probes.count()).isEqualTo(1);
        }
    }

    @Test
    void switchingTenantOutsideTransactionStillWorks() {
        TenantContext.set(facilityA);
        try (var s = TenantScope.bind(facilityB)) {
            assertThat(TenantContext.get()).isEqualTo(facilityB);
        }
        assertThat(TenantContext.get()).isEqualTo(facilityA);
    }

    @Test
    void bindingWithNoOuterTenantInsideTransactionWorks() {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            try (var s = TenantScope.bind(facilityA)) {
                assertThat(probes.findAll()).extracting(TenantProbe::getLabel).containsExactly("a");
            }
            assertThat(TenantContext.isSet()).isFalse();
        });
    }

    @Test
    void filterRestoredAfterNestedRepositoryCall() {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            Session session = em.unwrap(Session.class);

            // Filter not enabled before: the scoped call must leave it disabled.
            TenantContext.set(facilityA);
            assertThat(probes.findAll()).hasSize(1);
            assertThat(session.getEnabledFilter(TenantScopedEntity.FILTER_NAME)).isNull();

            // Filter already enabled with another value (an outer scope): restored, not left at A.
            session.enableFilter(TenantScopedEntity.FILTER_NAME)
                    .setParameter(TenantScopedEntity.FILTER_PARAM, facilityB);
            assertThat(probes.findAll()).extracting(TenantProbe::getLabel).containsExactly("a");
            var after = (FilterImpl) session.getEnabledFilter(TenantScopedEntity.FILTER_NAME);
            assertThat(after).isNotNull();
            assertThat(after.getParameter(TenantScopedEntity.FILTER_PARAM)).isEqualTo(facilityB);
            // A direct query sees only the outer scope's facility (B), not the inner call's.
            assertThat(em.createQuery("select p.label from TenantProbe p", String.class).getResultList())
                    .containsExactly("b");
        });
    }

    private static TenantProbe probe(String label) {
        TenantProbe p = new TenantProbe();
        p.setLabel(label);
        return p;
    }
}
