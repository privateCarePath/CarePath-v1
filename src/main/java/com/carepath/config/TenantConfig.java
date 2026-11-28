package com.carepath.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.carepath.tenant.TenantFilter;

/**
 * Registers the servlet filter that binds the tenant. {@link TenantFilter} runs
 * at order -99, immediately after Spring Security's chain (-100), so the
 * authenticated principal is available to it. The facility-verification filter
 * registration (legacy order -98) is added back in A1.
 */
@Configuration
public class TenantConfig {

    private static final int TENANT_FILTER_ORDER = -99;

    @Bean
    public FilterRegistrationBean<TenantFilter> tenantFilterRegistration() {
        FilterRegistrationBean<TenantFilter> registration = new FilterRegistrationBean<>(new TenantFilter());
        registration.setName("tenantFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(TENANT_FILTER_ORDER);
        return registration;
    }
}
