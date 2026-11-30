package com.carepath.cache;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for {@link SessionStateCache}: {@code carepath.cache.session.*}.
 */
@ConfigurationProperties(prefix = "carepath.cache.session")
public class SessionStateCacheProperties {

    /** Off means every request re-checks its session against the database. */
    private boolean enabled = true;

    /**
     * How long a session check is reused. The upper bound on how stale it can be
     * when a change bypasses the application (a direct database edit): every change
     * made through the application evicts it immediately.
     */
    private Duration ttl = Duration.ofSeconds(30);

    /** After a Redis failure, skip the cache for this long (legacy: 10s). */
    private Duration backoff = Duration.ofSeconds(10);

    public Duration getBackoff() {
        return backoff;
    }

    public void setBackoff(Duration backoff) {
        this.backoff = backoff;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getTtl() {
        return ttl;
    }

    public void setTtl(Duration ttl) {
        this.ttl = ttl;
    }
}
