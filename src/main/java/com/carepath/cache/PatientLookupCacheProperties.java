package com.carepath.cache;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code carepath.cache.patient-lookup.*}: the national-ID lookup cache (legacy defaults). */
@ConfigurationProperties(prefix = "carepath.cache.patient-lookup")
public class PatientLookupCacheProperties {

    /** Off: every lookup goes to the database. */
    private boolean enabled = true;

    /** How long a resolved number stays cached. Short: the entry only saves the person query. */
    private Duration ttl = Duration.ofSeconds(60);

    /** After a Redis failure, how long lookups skip the cache before trying it again. */
    private Duration backoff = Duration.ofSeconds(5);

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

    public Duration getBackoff() {
        return backoff;
    }

    public void setBackoff(Duration backoff) {
        this.backoff = backoff;
    }
}
