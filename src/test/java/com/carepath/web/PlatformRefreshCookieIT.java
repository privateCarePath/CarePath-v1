package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import jakarta.servlet.http.Cookie;

import com.carepath.domain.StaffType;
import com.carepath.security.Tokens;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Disadvantage #6: the operator's session survives a reload through its own rotating
 * refresh cookie, bounded by a 30-minute idle window and an 8-hour cap from sign-in.
 */
@AutoConfigureMockMvc
class PlatformRefreshCookieIT extends IntegrationTest {

    private static final String PASSWORD = "Operator-Pass-42";
    private static final String COOKIE = "carepath_platform_refresh";
    private static final String REFRESH = "/api/v1/platform/auth/refresh";
    private static final String LOGOUT = "/api/v1/platform/auth/logout";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private String email;
    private long adminId;

    @BeforeEach
    void operator() {
        email = "ops-" + UUID.randomUUID() + "@platform.test";
        adminId = jdbc.queryForObject("INSERT INTO platform_admin (email, password_hash) VALUES (?, ?) RETURNING id",
                Long.class, email, passwordEncoder.encode(PASSWORD));
    }

    @Test
    void login_setsThePlatformCookie_withEveryAttribute_andNoTokenInTheBody() throws Exception {
        MvcResult result = login();
        String header = setCookie(result);
        assertThat(header).startsWith(COOKIE + "=").contains("HttpOnly").contains("Secure")
                .contains("SameSite=Strict").contains("Path=/api/v1/platform/auth");
        assertThat(maxAge(header)).isPositive().isLessThanOrEqualTo(2700);
        String value = cookie(result).getValue();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(value).doesNotContain("refresh");
    }

    /**
     * The idle window counts from when the access token lapses, not from when it was issued:
     * an operator active until the access token's last minute still has 30 idle minutes.
     */
    @Test
    void theIdleWindow_startsWhenTheAccessTokenLapses() throws Exception {
        MvcResult result = login();
        long expiresIn = objectMapper.readTree(result.getResponse().getContentAsString()).get("expires_in").asLong();
        assertThat(maxAge(setCookie(result))).isBetween(expiresIn + 1800 - 5, expiresIn + 1800);
        assertThat(jdbc.queryForObject("SELECT expires_at >= issued_at + make_interval(secs => ?) + interval '30 minutes' - interval '5 seconds' "
                + "FROM platform_refresh_token WHERE platform_admin_id = ?", Boolean.class, expiresIn, adminId)).isTrue();
    }

    @Test
    void refresh_rotatesTheCookie_andReturnsATokenAndTheEmail() throws Exception {
        Cookie first = cookie(login());
        MvcResult refreshed = mockMvc.perform(post(REFRESH).cookie(first)).andExpect(status().isOk()).andReturn();

        Cookie second = cookie(refreshed);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        JsonNode body = objectMapper.readTree(refreshed.getResponse().getContentAsString());
        assertThat(body.get("email").asText()).isEqualTo(email);
        assertThat(body.get("expires_in").asLong()).isEqualTo(900);
        mockMvc.perform(get("/api/v1/platform/facilities").param("status", "REJECTED")
                        .header("Authorization", "Bearer " + body.get("token").asText()))
                .andExpect(status().isOk());
    }

    @Test
    void refresh_withoutACookie_is401() throws Exception {
        mockMvc.perform(post(REFRESH)).andExpect(status().isUnauthorized());
    }

    @Test
    void refresh_withAStaffCookie_is401() throws Exception {
        String staffRaw = staffRefreshToken();
        mockMvc.perform(post(REFRESH).cookie(new Cookie(COOKIE, staffRaw))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE token_hash = ? AND used_at IS NULL",
                Integer.class, Tokens.sha256Hex(staffRaw))).isEqualTo(1);
    }

    @Test
    void staffRefresh_ignoresThePlatformCookie() throws Exception {
        Cookie platform = cookie(login());
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(platform)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(REFRESH).cookie(platform)).andExpect(status().isOk());
    }

    @Test
    void refresh_replayedToken_revokesEveryOpenToken_andAudits() throws Exception {
        Cookie a = cookie(login());
        Cookie b = cookie(mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isOk()).andReturn());

        mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(REFRESH).cookie(b)).andExpect(status().isUnauthorized());
        assertThat(actions()).containsExactly("LOGIN_SUCCEEDED", "REFRESH_REUSE");
    }

    @Test
    void refresh_raceOfTheSameToken_isAReplay() throws Exception {
        Cookie a = cookie(login());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return mockMvc.perform(post(REFRESH).cookie(a)).andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_refresh_token WHERE platform_admin_id = ? "
                + "AND used_at IS NULL AND revoked_at IS NULL", Integer.class, adminId)).isZero();
    }

    @Test
    void refresh_afterTheIdleWindow_is401_andClearsTheCookie() throws Exception {
        Cookie a = cookie(login());
        jdbc.update("UPDATE platform_refresh_token SET expires_at = now() - interval '1 second' "
                + "WHERE platform_admin_id = ?", adminId);

        MvcResult refused = mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isUnauthorized()).andReturn();
        assertThat(maxAge(setCookie(refused))).isZero();
    }

    @Test
    void refresh_neverReachesPastTheSessionCap() throws Exception {
        Cookie a = cookie(login());
        jdbc.update("UPDATE platform_refresh_token SET session_started_at = now() - interval '7 hours 50 minutes' "
                + "WHERE platform_admin_id = ?", adminId);

        MvcResult refreshed = mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isOk()).andReturn();
        assertThat(maxAge(setCookie(refreshed))).isPositive().isLessThanOrEqualTo(600);
        assertThat(jdbc.queryForObject("SELECT expires_at <= session_started_at + interval '8 hours' "
                + "FROM platform_refresh_token WHERE platform_admin_id = ? AND used_at IS NULL", Boolean.class, adminId))
                .isTrue();
    }

    @Test
    void refresh_inactiveOperator_is401_andClearsTheCookie() throws Exception {
        Cookie a = cookie(login());
        jdbc.update("UPDATE platform_admin SET active = false WHERE id = ?", adminId);

        MvcResult refused = mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isUnauthorized()).andReturn();
        assertThat(maxAge(setCookie(refused))).isZero();
    }

    @Test
    void logout_revokesTheToken_clearsTheCookie_andAudits() throws Exception {
        Cookie a = cookie(login());
        MvcResult out = mockMvc.perform(post(LOGOUT).cookie(a)).andExpect(status().isOk()).andReturn();

        assertThat(maxAge(setCookie(out))).isZero();
        mockMvc.perform(post(REFRESH).cookie(a)).andExpect(status().isUnauthorized());
        assertThat(actions()).containsExactly("LOGIN_SUCCEEDED", "LOGOUT");
    }

    @Test
    void logout_withoutACookie_is200() throws Exception {
        mockMvc.perform(post(LOGOUT)).andExpect(status().isOk());
    }

    private MvcResult login() throws Exception {
        return mockMvc.perform(post("/api/v1/platform/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
    }

    private static Cookie cookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(COOKIE);
        assertThat(cookie).as("platform refresh cookie").isNotNull();
        return cookie;
    }

    private static String setCookie(MvcResult result) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(COOKIE + "=")).findFirst()
                .orElseThrow(() -> new AssertionError("no " + COOKIE + " Set-Cookie header"));
    }

    private static long maxAge(String setCookie) {
        for (String part : setCookie.split(";")) {
            String p = part.trim();
            if (p.startsWith("Max-Age=")) {
                return Long.parseLong(p.substring("Max-Age=".length()));
            }
        }
        throw new AssertionError("no Max-Age in " + setCookie);
    }

    private List<String> actions() {
        return jdbc.queryForList("SELECT action FROM platform_admin_audit_log WHERE platform_admin_id = ? ORDER BY id",
                String.class, adminId);
    }

    /** A real, unused staff refresh token, to prove the realms never share one. */
    private String staffRefreshToken() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        StaffFixtures.Member member = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        String raw = Tokens.newOpaqueToken();
        jdbc.update("INSERT INTO refresh_token (subject_type, user_id, facility_id, token_hash, expires_at) "
                + "VALUES ('STAFF', ?, ?, ?, now() + interval '1 day')", member.userId(), member.facilityId(),
                Tokens.sha256Hex(raw));
        return raw;
    }
}
