package com.carepath.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V8: one licence key per live clinic. The key folds digits, spaces, dashes and case;
 * a REJECTED clinic does not hold its key.
 */
class V8FacilityLicenceKeyIT extends IntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void key_foldsDigitsSpacesDashesAndCase() {
        assertThat(jdbc.queryForObject("SELECT carepath_license_key(' moh-mn ٢٠٢٤ 04417 ')", String.class))
                .isEqualTo("MOHMN202404417");
        assertThat(jdbc.queryForObject("SELECT carepath_license_key(NULL)", String.class)).isNull();
    }

    @Test
    void facility_licenseKey_isGenerated() {
        String tag = tag();
        long id = facility("abc-۱۲-" + tag, "PENDING");
        assertThat(jdbc.queryForObject("SELECT license_key FROM facility WHERE id = ?", String.class, id))
                .isEqualTo("ABC12" + tag.toUpperCase());
    }

    @Test
    void twoLiveClinics_cannotShareAKey() {
        String tag = tag();
        facility("AB-1-" + tag, "PENDING");
        assertThatThrownBy(() -> facility("ab 1 " + tag, "VERIFIED"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_facility_license_key_live");
    }

    @Test
    void rejectedClinic_doesNotBlock() {
        String tag = tag();
        long rejected = facility("AB-2-" + tag, "REJECTED");
        long pending = facility("AB2" + tag, "PENDING");
        assertThat(rejected).isNotEqualTo(pending);
    }

    @Test
    void noLicence_isNotAKey() {
        long first = facility(null, "PENDING");
        long second = facility(null, "PENDING");
        assertThat(first).isNotEqualTo(second);
    }

    private static String tag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private long facility(String licence, String status) {
        return jdbc.queryForObject("""
                INSERT INTO facility (type, name, phone, license_number, verification_status, rejection_reason)
                VALUES ('CLINIC', 'V8 clinic', '0862345561', ?, ?, ?) RETURNING id""",
                Long.class, licence, status, "REJECTED".equals(status) ? "test" : null);
    }
}
