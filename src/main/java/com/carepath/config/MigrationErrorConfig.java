package com.carepath.config;

import java.util.Properties;

import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * Keeps a row's values out of the error of a migration that fails on live data. When migrations have a user
 * of their own, as in production, Spring gives them a connection without the pool's
 * {@code data-source-properties}, so the same setting is made here.
 */
@Configuration
class MigrationErrorConfig {

    @Bean
    FlywayConfigurationCustomizer migrationErrorsWithoutValues() {
        return configuration -> {
            if (configuration.getDataSource() instanceof SimpleDriverDataSource ownConnection) {
                Properties properties = new Properties();
                if (ownConnection.getConnectionProperties() != null) {
                    properties.putAll(ownConnection.getConnectionProperties());
                }
                properties.setProperty("logServerErrorDetail", "false");
                ownConnection.setConnectionProperties(properties);
            }
        };
    }
}
