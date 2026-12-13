package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Audit finding L1: the per-IP bucket is keyed on the connection's address, never
 * on a header the client writes. Rotating {@code X-Forwarded-For} used to buy a
 * fresh bucket on every request; the real client address behind the proxy is
 * resolved by Tomcat's RemoteIpValve, which trusts only internal proxies.
 *
 * <p>Ported from the legacy test, which drove {@code RateLimitFilter}; the filter
 * is wired in A2, so this drives the same key derivation — {@link RateLimitKeys#ip}
 * into a capacity-one limiter — directly. The end-to-end header behaviour over real
 * HTTP is {@code ForwardedHeaderStrategyIT}.
 */
class RateLimitClientAddressTest {

    private final RateLimitKeys keys = new RateLimitKeys("unit-test-rate-limit-key-secret-0123456789",
            new ClientAddressResolver());

    @Test
    void rotatingXForwardedFor_doesNotEscapeThePerIpLimit() {
        RateLimiter limiter = capacityOne();

        assertThat(limiter.tryConsume(keys.ip(request("203.0.113.10", "198.51.100.1")))).isTrue();
        assertThat(limiter.tryConsume(keys.ip(request("203.0.113.10", "198.51.100.2")))).isFalse();
        assertThat(limiter.tryConsume(keys.ip(request("203.0.113.10", "198.51.100.3")))).isFalse();
    }

    @Test
    void aDifferentConnectionAddress_isADifferentBucket() {
        RateLimiter limiter = capacityOne();

        assertThat(limiter.tryConsume(keys.ip(request("203.0.113.10", null)))).isTrue();
        assertThat(limiter.tryConsume(keys.ip(request("203.0.113.11", null)))).isTrue();
    }

    /** A0 carry: through the filter itself, rotating X-Forwarded-For does not escape the login IP bucket. */
    @Test
    void throughTheFilter_rotatingXForwardedFor_doesNotEscapeTheLoginIpLimit() throws Exception {
        CarePathSecurityProperties.RateLimit config = new CarePathSecurityProperties.RateLimit();
        config.getLoginIp().setCapacity(1);
        Set<String> seen = new HashSet<>();
        RateLimitPolicy policy = new RateLimitPolicy((bucket, capacity, window, mode) -> key ->
                !bucket.endsWith("-ip") || seen.add(bucket + key), keys, config,
                new com.fasterxml.jackson.databind.ObjectMapper());
        RateLimitFilter filter = new RateLimitFilter(policy, new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules());

        int[] statuses = new int[3];
        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = request("203.0.113.10", "198.51.100." + i);
            request.setRequestURI("/api/v1/auth/login");
            request.setContentType("application/json");
            request.setContent(("{\"email\":\"u" + i + "@b.test\",\"facility_id\":1}").getBytes());
            org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(200));
            statuses[i] = response.getStatus();
        }
        assertThat(statuses).containsExactly(200, 429, 429);
    }

    /** Capacity one per key, in memory: only the key derivation is under test here. */
    private static RateLimiter capacityOne() {
        Set<String> seen = new HashSet<>();
        return seen::add;
    }

    private static MockHttpServletRequest request(String remoteAddr, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/persons/preview");
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
