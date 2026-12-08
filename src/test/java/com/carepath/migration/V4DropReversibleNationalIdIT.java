package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V4 (D17): the person row keeps only the one-way fingerprint of the national ID,
 * never a copy that can be turned back into the number.
 */
class V4DropReversibleNationalIdIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void reversibleNationalIdColumnsAreGone() {
        for (String gone : new String[] {"national_id_enc", "national_id_masked", "birth_governorate"}) {
            assertThat(column("person", gone)).as(gone).isFalse();
        }
        for (String kept : new String[] {"national_id_hash", "date_of_birth", "gender"}) {
            assertThat(column("person", kept)).as(kept).isTrue();
        }
    }

    private boolean column(String table, String column) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = ? AND column_name = ?)",
                Boolean.class, table, column));
    }
}
