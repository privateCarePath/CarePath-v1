package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

/**
 * Filter ordering. A0 registers only the tenant filter; the
 * facility-verification, session-check and idempotency orderings are restored
 * in A1 and later phases as those filters arrive.
 */
class FilterOrderTest {

    @Test
    void tenantFilterIsRegisteredAtOrderMinus99() {
        FilterRegistrationBean<?> tenantFilter = new TenantConfig().tenantFilterRegistration();

        assertThat(tenantFilter.getOrder()).isEqualTo(-99);
    }

    @Test
    void facilityVerificationFilterRunsRightAfterTheTenantFilter() {
        FilterRegistrationBean<?> gate = new TenantConfig().facilityVerificationFilterRegistration(null, null);

        assertThat(gate.getOrder()).isEqualTo(-98);
        assertThat(gate.getUrlPatterns()).containsExactly("/*");
    }
}
