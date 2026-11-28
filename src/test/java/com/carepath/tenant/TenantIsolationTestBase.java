package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.domain.TenantProbe;
import com.carepath.repository.TenantProbeRepository;
import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Tenant isolation against a real PostgreSQL, using the test-only
 * {@link TenantProbe} entity (legacy used real domain entities that do not exist
 * yet). Facilities are inserted with JDBC; probe rows are written inside
 * {@link TenantScope#bind(Long)}.
 */
abstract class TenantIsolationTestBase extends IntegrationTest {

    private static final String SHARED_LABEL = "shared-label";

    @Autowired
    private TenantProbeRepository probes;
    @Autowired
    private JdbcTemplate jdbc;

    private long facilityA;
    private long facilityB;
    private long probeA1;
    private long probeA2;
    private long probeB1;

    @BeforeEach
    void resetAndSeed() {
        TenantContext.clear();
        // Raw truncate, bypassing Hibernate/tenant filter, for a clean slate per test.
        jdbc.execute("TRUNCATE tenant_probe, facility RESTART IDENTITY CASCADE");
        facilityA = insertFacility("CLINIC", "Alpha Clinic");
        facilityB = insertFacility("HOSPITAL", "Beta Hospital");

        try (var scope = TenantScope.bind(facilityA)) {
            probeA1 = probes.save(probe(SHARED_LABEL)).getId();
            probeA2 = probes.save(probe("a-only")).getId();
        }
        try (var scope = TenantScope.bind(facilityB)) {
            probeB1 = probes.save(probe(SHARED_LABEL)).getId();
        }
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void findAll_returnsOnlyTheCurrentTenantsRows() {
        TenantContext.set(facilityA);
        assertThat(probes.findAll()).extracting(TenantProbe::getId)
                .containsExactlyInAnyOrder(probeA1, probeA2);
        // Nothing returned may ever belong to another facility.
        assertThat(probes.findAll()).allSatisfy(p -> assertThat(p.getFacilityId()).isEqualTo(facilityA));

        TenantContext.set(facilityB);
        assertThat(probes.findAll()).extracting(TenantProbe::getId).containsExactly(probeB1);
    }

    @Test
    void findById_seesOwnRows_andNeverAnotherFacilitys() {
        TenantContext.set(facilityA);
        assertThat(probes.findById(probeA1)).isPresent();
        // Another facility's row is invisible: empty, not the entity.
        assertThat(probes.findById(probeB1)).isEmpty();
        assertThat(probes.existsById(probeB1)).isFalse();
        assertThat(probes.existsById(probeA1)).isTrue();

        TenantContext.set(facilityB);
        assertThat(probes.findById(probeB1)).isPresent();
        assertThat(probes.findById(probeA1)).isEmpty();
        assertThat(probes.findById(probeA2)).isEmpty();
    }

    @Test
    void customQueries_returnOnlyTheCurrentTenantsRows() {
        TenantContext.set(facilityA);
        assertThat(probes.findByLabel(SHARED_LABEL)).extracting(TenantProbe::getId).containsExactly(probeA1);

        TenantContext.set(facilityB);
        assertThat(probes.findByLabel(SHARED_LABEL)).extracting(TenantProbe::getId).containsExactly(probeB1);
        assertThat(probes.findByLabel("a-only")).isEmpty();
    }

    @Test
    void save_withSpoofedFacilityId_isOverriddenByTenantContext() {
        TenantContext.set(facilityA);

        TenantProbe spoofed = probe("mallory");
        spoofed.setFacilityId(facilityB); // client lies about which facility it belongs to
        TenantProbe saved = probes.save(spoofed);

        // Stamped with the context tenant (A), not the spoofed value (B).
        assertThat(saved.getFacilityId()).isEqualTo(facilityA);
        long savedId = saved.getId();
        assertThat(probes.findById(savedId)).isPresent();

        TenantContext.set(facilityB);
        assertThat(probes.findById(savedId)).isEmpty();
        assertThat(probes.findByLabel("mallory")).isEmpty();
    }

    @Test
    void update_acrossFacilities_isRefusedByThePreUpdateGuard() {
        TenantProbe detached;
        TenantContext.set(facilityA);
        detached = probes.findById(probeA1).orElseThrow();

        // Another facility's request tries to write A's row.
        TenantContext.set(facilityB);
        detached.setLabel("hijacked");
        assertThatThrownBy(() -> probes.saveAndFlush(detached)).satisfies(ex -> {
            Throwable t = ex;
            while (t != null && !(t instanceof TenantIsolationException)) {
                t = t.getCause();
            }
            assertThat(t).as("TenantIsolationException in cause chain of " + ex).isNotNull();
        });

        assertThat(jdbc.queryForObject("SELECT label FROM tenant_probe WHERE id = ?", String.class, probeA1))
                .isEqualTo(SHARED_LABEL);
    }

    private long insertFacility(String type, String name) {
        return jdbc.queryForObject(
                "INSERT INTO facility (type, name, verification_status) VALUES (?, ?, 'VERIFIED') RETURNING id",
                Long.class, type, name);
    }

    private static TenantProbe probe(String label) {
        TenantProbe p = new TenantProbe();
        p.setLabel(label);
        return p;
    }
}
