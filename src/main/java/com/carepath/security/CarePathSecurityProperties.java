package com.carepath.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalised security settings, bound from {@code carepath.security.*} (see
 * {@code application.yml}). A0 binds only the CORS policy; the JWT, rate-limit,
 * lockout, Cloudflare and Turnstile sections return with their consumers (A1/A2).
 */
@ConfigurationProperties(prefix = "carepath.security")
public class CarePathSecurityProperties {

    private final Cors cors = new Cors();

    public Cors getCors() {
        return cors;
    }

    /**
     * Cross-origin policy. Origins are listed exactly; a wildcard is never
     * accepted (the API allows credentials, so {@code *} would be unsafe and is in
     * any case forbidden alongside credentials).
     */
    public static class Cors {

        /** Exact allowed origins, e.g. {@code https://app.carepath.example}. Empty = none. */
        private List<String> allowedOrigins = new ArrayList<>();

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }
}
