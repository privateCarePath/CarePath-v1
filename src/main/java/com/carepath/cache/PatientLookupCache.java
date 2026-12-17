package com.carepath.cache;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Remembers, per clinic and for a short TTL, which patient a national-ID fingerprint
 * resolved to, so a repeat lookup skips the person query.
 *
 * <p>The cache shortens how the row is found, never what is returned: the caller
 * re-reads the patient through the tenant-filtered repository, so a cached id that
 * is not a patient of the bound clinic (stale, or planted) falls through to the
 * database query; and the audit row is written on the result either way. The key
 * holds the clinic id and the HMAC fingerprint, never the number. Redis failures
 * are misses (fail open): the database answers.
 */
@Component
@EnableConfigurationProperties(PatientLookupCacheProperties.class)
public class PatientLookupCache {

    private static final Logger log = LoggerFactory.getLogger(PatientLookupCache.class);
    private static final String KEY_PREFIX = "carepath:patient-lookup:v1:";

    private final StringRedisTemplate redis;
    private final PatientLookupCacheProperties properties;
    private final RedisAvailability availability;

    public PatientLookupCache(StringRedisTemplate redis, PatientLookupCacheProperties properties) {
        this.redis = redis;
        this.properties = properties;
        this.availability = new RedisAvailability(log, "Patient lookup cache", "serving lookups from the database",
                properties.getBackoff(), () -> { });
    }

    public static String key(long facilityId, String nationalIdHash) {
        return KEY_PREFIX + facilityId + ":" + nationalIdHash;
    }

    public Optional<Long> findPatientId(long facilityId, String nationalIdHash) {
        if (!properties.isEnabled() || !availability.shouldTry()) {
            return Optional.empty();
        }
        try {
            String cached = redis.opsForValue().get(key(facilityId, nationalIdHash));
            availability.succeeded();
            return parse(cached);
        } catch (RuntimeException e) {
            availability.failed(e);
            return Optional.empty();
        }
    }

    public void store(long facilityId, String nationalIdHash, long patientId) {
        if (!properties.isEnabled() || !availability.shouldTry()) {
            return;
        }
        try {
            redis.opsForValue().set(key(facilityId, nationalIdHash), Long.toString(patientId), properties.getTtl());
            availability.succeeded();
        } catch (RuntimeException e) {
            availability.failed(e);
        }
    }

    private static Optional<Long> parse(String cached) {
        if (cached == null) {
            return Optional.empty();
        }
        try {
            long id = Long.parseLong(cached);
            return id > 0 ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
