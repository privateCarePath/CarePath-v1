package com.carepath.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class PatientLookupCacheTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private PatientLookupCache cache;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        cache = new PatientLookupCache(redis, new PatientLookupCacheProperties());
    }

    @Test
    void key_namesTheClinicAndTheFingerprint_neverTheNumber() {
        assertThat(PatientLookupCache.key(7L, "abc123")).isEqualTo("carepath:patient-lookup:v1:7:abc123");
    }

    @Test
    void store_writesWithTheTtl() {
        cache.store(7L, "abc", 42L);
        verify(values).set(eq(PatientLookupCache.key(7L, "abc")), eq("42"), eq(Duration.ofSeconds(60)));
    }

    @Test
    void find_returnsTheCachedId() {
        when(values.get(PatientLookupCache.key(7L, "abc"))).thenReturn("42");
        assertThat(cache.findPatientId(7L, "abc")).contains(42L);
    }

    @Test
    void find_ignoresGarbage() {
        when(values.get(anyString())).thenReturn("not-a-number");
        assertThat(cache.findPatientId(7L, "abc")).isEmpty();
        when(values.get(anyString())).thenReturn("-3");
        assertThat(cache.findPatientId(7L, "abc")).isEmpty();
    }

    @Test
    void redisDown_isAMiss_andStoreIsSkipped() {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(cache.findPatientId(7L, "abc")).isEmpty();
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        cache.store(7L, "abc", 42L);
    }

    @Test
    void disabled_neverTouchesRedis() {
        PatientLookupCacheProperties off = new PatientLookupCacheProperties();
        off.setEnabled(false);
        PatientLookupCache disabled = new PatientLookupCache(redis, off);
        assertThat(disabled.findPatientId(7L, "abc")).isEmpty();
        disabled.store(7L, "abc", 42L);
        org.mockito.Mockito.verifyNoInteractions(values);
    }
}
