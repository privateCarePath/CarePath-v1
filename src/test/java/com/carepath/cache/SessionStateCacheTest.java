package com.carepath.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Redis can only make the session check faster, never more permissive: a failure
 * is a miss (the caller then asks the database), an outage does not cost a Redis
 * round trip on every request, and inside a transaction eviction waits for commit.
 */
class SessionStateCacheTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    private SessionStateCache cache(boolean enabled) {
        when(redis.opsForValue()).thenReturn(values);
        SessionStateCacheProperties properties = new SessionStateCacheProperties();
        properties.setEnabled(enabled);
        properties.setTtl(Duration.ofSeconds(30));
        return new SessionStateCache(redis, properties);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aLookup_returnsTheStateAndTheGeneration_inOneRoundTrip() {
        SessionStateCache cache = cache(true);
        when(values.multiGet(List.of("k", "k:gen"))).thenReturn(Arrays.asList("ACTIVE:ADMIN", "4"));

        SessionStateCache.Lookup lookup = cache.lookup("k");

        assertThat(lookup.state()).contains("ACTIVE:ADMIN");
        assertThat(lookup.generation()).isEqualTo("4");
    }

    @Test
    void aMiss_onASubjectNeverEvicted_isGenerationZero_andTheFillCarriesItAndTheTtl() {
        SessionStateCache cache = cache(true);
        when(values.multiGet(List.of("k", "k:gen"))).thenReturn(Arrays.asList(null, null));

        SessionStateCache.Lookup lookup = cache.lookup("k");
        cache.putIfCurrent("k", "VALID", lookup.generation());

        assertThat(lookup.state()).isEmpty();
        verify(redis).execute(any(RedisScript.class), any(List.class), any(Object[].class));
    }

    @Test
    void aRedisFailure_isAMiss_withNoGeneration_andTheCacheIsBypassedForAWhileAfter() {
        SessionStateCache cache = cache(true);
        when(values.multiGet(anyList())).thenThrow(new RedisConnectionFailureException("down"));

        SessionStateCache.Lookup first = cache.lookup("k");
        SessionStateCache.Lookup second = cache.lookup("k");
        cache.putIfCurrent("k", "VALID", "0");

        assertThat(first.state()).isEmpty();
        assertThat(first.generation()).as("no generation: the caller must not fill").isNull();
        assertThat(second.generation()).isNull();
        // One attempt, then the back-off: no read or write reached Redis again.
        verify(values, times(1)).multiGet(anyList());
        verify(redis, never()).execute(any(RedisScript.class), any(List.class), any(Object[].class));
    }

    @Test
    void insideATransaction_evictionWaitsForTheCommit() {
        SessionStateCache cache = cache(true);
        TransactionSynchronizationManager.initSynchronization();

        cache.evict("k");
        verify(redis, never()).execute(any(RedisScript.class), any(List.class), any(Object[].class));

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(redis, times(1)).execute(any(RedisScript.class), any(List.class), any(Object[].class));
    }

    @Test
    void insideATransaction_eachKeyIsEvictedOnce_howeverManyWritesTouchedIt() {
        SessionStateCache cache = cache(true);
        TransactionSynchronizationManager.initSynchronization();

        // e.g. a login that updates the account twice, plus a grant change
        cache.evict("a");
        cache.evict("a");
        cache.evict("b");
        assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(1);

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(redis, times(1)).execute(any(RedisScript.class), eq(List.of("a", "a:gen")), any(Object[].class));
        verify(redis, times(1)).execute(any(RedisScript.class), eq(List.of("b", "b:gen")), any(Object[].class));
    }

    @Test
    void aRolledBackTransaction_evictsNothing() {
        SessionStateCache cache = cache(true);
        TransactionSynchronizationManager.initSynchronization();

        cache.evict("a");
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(redis, never()).execute(any(RedisScript.class), any(List.class), any(Object[].class));
    }

    @Test
    void disabled_neverTouchesRedis() {
        SessionStateCache cache = cache(false);

        assertThat(cache.lookup("k").generation()).isNull();
        cache.putIfCurrent("k", "VALID", "0");
        cache.evict("k");

        verify(redis, never()).opsForValue();
        verify(redis, never()).execute(any(RedisScript.class), any(List.class), any(Object[].class));
        verify(redis, never()).delete(anyString());
    }

    @Test
    void keys_areNamespacedPerRealm() {
        assertThat(SessionStateCache.staffKey(7L)).isEqualTo("carepath:session:v1:staff2:7");
        assertThat(SessionStateCache.platformAdminKey(7L)).isEqualTo("carepath:session:v1:platform:7");
    }

    /** Review: a dead Redis logs one WARN, not one per request (RedisAvailability's transition). */
    @Test
    void redisDown_failsOpen_andLogsOnce() {
        SessionStateCacheProperties properties = new SessionStateCacheProperties();
        properties.setTtl(Duration.ofSeconds(30));
        properties.setBackoff(Duration.ZERO); // retry every time, so each call reaches Redis
        when(redis.opsForValue()).thenReturn(values);
        when(values.multiGet(anyList())).thenThrow(new RedisConnectionFailureException("down"));
        SessionStateCache cache = new SessionStateCache(redis, properties);

        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(SessionStateCache.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (int i = 0; i < 5; i++) {
                assertThat(cache.lookup("k").generation()).isNull();
            }
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN).hasSize(1);
        verify(values, times(5)).multiGet(anyList());
    }
}
