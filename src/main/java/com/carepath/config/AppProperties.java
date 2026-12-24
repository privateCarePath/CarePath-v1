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

    /** The address of a page of the app, with a one-time token after {@code #}, which no server ever sees. */
    public String oneTimeLink(String page, String token) {
        String site = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return site + page + "#token=" + token;
    }
}
