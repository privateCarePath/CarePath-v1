package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.support.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The filter on the real chain against real Redis (AUTH-R2, AUTH-R3). Rate limiting is off elsewhere in tests. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "carepath.security.rate-limit.enabled=true")
class RateLimitIT extends IntegrationTest {

    private static final AtomicInteger NEXT = new AtomicInteger(1);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void login_isRateLimited_afterTheConfiguredNumberOfAttempts_beforeTheController() throws Exception {
        String ip = nextIp();
        String email = "probe-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            staffLogin(ip, email).andExpect(status().isUnauthorized());
        }
        staffLogin(ip, email)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void theOperatorLoginEndpoint_isRateLimited_andThrottledAttemptsLeaveNoAuditRow() throws Exception {
        String ip = nextIp();
        String email = "throttle-" + UUID.randomUUID() + "@platform.test";
        for (int i = 0; i < 5; i++) {
            platformLogin(ip, email).andExpect(status().isUnauthorized());
        }
        int before = audits();
        platformLogin(ip, email).andExpect(status().isTooManyRequests());
        assertThat(audits()).as("throttled before the service").isEqualTo(before);
    }

    @Test
    void portalLogin_isRateLimited() throws Exception {
        String ip = nextIp();
        String email = "patient-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            portalLogin(ip, email).andExpect(status().isUnauthorized());
        }
        portalLogin(ip, email)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    private ResultActions portalLogin(String ip, String email) throws Exception {
        return mockMvc.perform(post("/api/v1/portal/auth/login").with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                Map.of("email", email, "password", "Wrong-Pass-1"))));
    }

    private ResultActions staffLogin(String ip, String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                Map.of("email", email, "password", "Wrong-Pass-1", "facility_id", 1))));
    }

    private ResultActions platformLogin(String ip, String email) throws Exception {
        return mockMvc.perform(post("/api/v1/platform/auth/login").with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                Map.of("email", email, "password", "Wrong-Pass-1"))));
    }

    private int audits() {
        return jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log", Integer.class);
    }

    private static String nextIp() {
        int n = NEXT.getAndIncrement();
        return "203.0." + (n / 250) + "." + (n % 250 + 1);
    }
}
