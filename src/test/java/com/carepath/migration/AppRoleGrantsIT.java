package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The deployed application connects as carepath_app, while every other integration test
 * connects as the owner. A migration that adds a table or sequence without the conditional
 * carepath_app grants passes those tests and fails in production, as V9 did (review #7,
 * finding B1; fresh review, finding I3). This checks the whole schema at once.
 * tenant_probe comes from a test-only migration (db/testmigration) and never ships.
 */
class AppRoleGrantsIT extends IntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void everyTableAndSequence_isReachableByTheAppRole() {
        assertThat(jdbc.queryForList("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind IN ('r', 'S')
                  AND c.relname NOT IN ('flyway_schema_history', 'tenant_probe', 'tenant_probe_id_seq')
                  AND NOT CASE c.relkind
                        WHEN 'r' THEN has_table_privilege('carepath_app', c.oid, 'SELECT')
                        ELSE has_sequence_privilege('carepath_app', c.oid, 'USAGE') END
                ORDER BY c.relname
                """, String.class))
                .as("tables and sequences without carepath_app grants: add the conditional GRANT block")
                .isEmpty();
    }
}
