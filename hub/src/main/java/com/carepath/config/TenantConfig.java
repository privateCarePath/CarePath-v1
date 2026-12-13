package com.carepath.config;

import com.carepath.repository.FacilityRepository;
import com.carepath.security.FacilityVerificationFilter;
import com.carepath.tenant.TenantFilter;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the servlet filters that run right after Spring Security's chain
 * (-100), in this order:
 * <ol>
 *   <li>{@link TenantFilter} at -99 binds the tenant from the authenticated principal;</li>
 *   <li>{@link FacilityVerificationFilter} at -98 refuses the request unless that
 *       facility is VERIFIED right now (legacy order).</li>
 * </ol>
 */
@Configuration
public class TenantConfig {

    private static final int TENANT_FILTER_ORDER = -99;
    private static final int FACILITY_VERIFICATION_FILTER_ORDER = -98;

    @Bean
    public FilterRegistrationBean<TenantFilter> tenantFilterRegistration() {
        FilterRegistrationBean<TenantFilter> registration = new FilterRegistrationBean<>(new TenantFilter());
        registration.setName("tenantFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(TENANT_FILTER_ORDER);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<FacilityVerificationFilter> facilityVerificationFilterRegistration(
            FacilityRepository facilities, ObjectMapper objectMapper) {
        FilterRegistrationBean<FacilityVerificationFilter> registration =
                new FilterRegistrationBean<>(new FacilityVerificationFilter(facilities, objectMapper));
        registration.setName("facilityVerificationFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(FACILITY_VERIFICATION_FILTER_ORDER);
        return registration;
    }
}
