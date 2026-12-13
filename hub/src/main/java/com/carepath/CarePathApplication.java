package com.carepath;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * Entry point for the CarePath backend, a multi-tenant clinic/hospital records
 * system. Every domain table is scoped by {@code facility_id}; the schema is
 * owned and versioned by Flyway.
 *
 * <p>Authentication is stateless JWT: {@link UserDetailsServiceAutoConfiguration}
 * is excluded so Spring Boot does not auto-create an unused in-memory user (and
 * log a generated password) — the application never authenticates against a
 * {@code UserDetailsService}.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class CarePathApplication {

    public static void main(String[] args) {
        SpringApplication.run(CarePathApplication.class, args);
    }
}
