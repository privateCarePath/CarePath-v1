package com.carepath.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The application as it is deployed: it connects as a login that holds only the
 * {@code carepath_app} grants, while Flyway migrates as the owner. A statement the
 * runtime role may not run (a missing grant, a row lock on a table it may not update)
 * fails here, where the owner-connected {@link IntegrationTest} would pass.
 */
public abstract class AppRoleIntegrationTest extends IntegrationTest {

    @DynamicPropertySource
    static void appRole(DynamicPropertyRegistry registry) {
        // Bound onto the Hikari pool after the datasource is built, so these win over spring.datasource.*.
        registry.add("spring.datasource.hikari.username", () -> "carepath_app_it");
        registry.add("spring.datasource.hikari.password", () -> "it-app-role-password");
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }
}
