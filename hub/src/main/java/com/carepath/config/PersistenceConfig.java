package com.carepath.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import com.carepath.repository.TenantAwareJpaRepository;

/**
 * Makes {@link TenantAwareJpaRepository} the base class for every Spring Data
 * JPA repository in the application, so that by-id lookups honour the tenant
 * filter (see that class for the details). Entity scanning is left to Spring
 * Boot's defaults.
 */
@Configuration
@EnableJpaRepositories(
        basePackages = "com.carepath.repository",
        repositoryBaseClass = TenantAwareJpaRepository.class
)
public class PersistenceConfig {
}
