package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.repository.TenantProbeRepository;
import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** D5: a scoped repository call with no tenant bound fails closed, never unscoped. */
class TenantFailClosedIT extends IntegrationTest {

    @Autowired
    private TenantProbeRepository probes;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        TenantContext.clear();
        jdbc.execute("TRUNCATE tenant_probe, facility RESTART IDENTITY CASCADE");
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void scopedQueryWithoutTenantThrows() {
        assertThatThrownBy(() -> probes.findAll())
                .isInstanceOf(TenantIsolationException.class)
                .hasMessageContaining("findAll");
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> scopedCalls() {
        return java.util.stream.Stream.of(
                call("count", r -> r.count()),
                call("findByLabel", r -> r.findByLabel("x")),
                call("findAllPageable", r -> r.findAll(org.springframework.data.domain.PageRequest.of(0, 5))),
                call("deleteById", r -> r.deleteById(1L)),
                call("flush", r -> r.flush()),
                call("jpql", r -> r.findByLabelJpql("x")));
    }

    private static org.junit.jupiter.params.provider.Arguments call(
            String name, java.util.function.Consumer<TenantProbeRepository> action) {
        return org.junit.jupiter.params.provider.Arguments.of(name, action);
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0} without tenant throws")
    @org.junit.jupiter.params.provider.MethodSource("scopedCalls")
    void everyScopedCallWithoutTenantThrows(String name,
            java.util.function.Consumer<TenantProbeRepository> action) {
        assertThatThrownBy(() -> action.accept(probes)).isInstanceOf(TenantIsolationException.class);
    }

    @Test
    void findByIdWithoutTenantThrows() {
        assertThatThrownBy(() -> probes.findById(1L))
                .isInstanceOf(TenantIsolationException.class)
                .hasMessageContaining("findById");
    }

    @Test
    void saveWithoutTenantThrows() {
        var probe = new com.carepath.domain.TenantProbe();
        probe.setLabel("x");
        assertThatThrownBy(() -> probes.save(probe)).isInstanceOf(TenantIsolationException.class);
    }

    @Test
    void scopedQueryInsideTenantScopeWorks() {
        Long facilityId = jdbc.queryForObject(
                "INSERT INTO facility (type, name) VALUES ('CLINIC', 'Fail-closed clinic') RETURNING id",
                Long.class);
        try (var scope = TenantScope.bind(facilityId)) {
            var probe = new com.carepath.domain.TenantProbe();
            probe.setLabel("ok");
            probes.save(probe);
            assertThat(probes.findAll()).hasSize(1);
        }
        assertThat(TenantContext.isSet()).isFalse();
    }
}
