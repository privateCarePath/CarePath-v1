package com.carepath.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the frontend lives ({@code APP_BASE_URL}). Invite links are built from it
 * (D14): {@code {baseUrl}/invite#token=…}. Required, and https outside dev/test.
 */
@ConfigurationProperties(prefix = "carepath.app")
public class AppProperties {

    private String baseUrl;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }
}
