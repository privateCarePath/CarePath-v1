package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.carepath.security.RedisRateLimiter.FailMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The rate-limit filter over in-memory limiters: routes, keys, body handling and refusals (AUTH-R1…R4). */
class RateLimitFilterTest {

    private final Map<String, Integer> used = new HashMap<>();
    private final Map<String, Integer> capacities = new HashMap<>();
    private boolean storeDown;

    private final RateLimitPolicy.LimiterFactory factory = (bucket, capacity, window, failMode) -> {
        capacities.put(bucket, capacity);
        return key -> {
            if (storeDown && failMode == FailMode.CLOSED) {
                throw new RateLimitUnavailableException();
            }
            int count = used.merge(bucket + "|" + key, 1, Integer::sum);
            return count <= capacity;
        };
    };

    private final RateLimitKeys keys = new RateLimitKeys("unit-test-rate-limit-key-secret-0123456789",
            new ClientAddressResolver());
    private final RateLimitPolicy policy = new RateLimitPolicy(factory, keys,
            new CarePathSecurityProperties.RateLimit(), new ObjectMapper());
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final RateLimitFilter filter = new RateLimitFilter(policy, mapper);
    /** Runs after the robot check, which is not under test here. */
    private final AccountRateLimitFilter accountFilter = new AccountRateLimitFilter(policy, mapper);

    @Test
    void login_isLimitedPerAccount_andPerIp() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(login("/api/v1/auth/login", "a@b.test", 7, "203.0.113.1").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse refused = login("/api/v1/auth/login", "a@b.test", 7, "203.0.113.2");
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isEqualTo("60");
        assertThat(refused.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"").doesNotContain("a@b.test");

        // Same account, other facility: another account bucket. Case does not open a new one.
        assertThat(login("/api/v1/auth/login", "a@b.test", 8, "203.0.113.3").getStatus()).isEqualTo(200);
        assertThat(login("/api/v1/auth/login", "A@B.test", 7, "203.0.113.4").getStatus()).isEqualTo(429);

        // Per IP: 60 a minute across accounts.
        for (int i = 0; i < 60; i++) {
            login("/api/v1/auth/login", "u" + i + "@b.test", 1, "198.51.100.9");
        }
        assertThat(login("/api/v1/auth/login", "fresh@b.test", 1, "198.51.100.9").getStatus()).isEqualTo(429);
    }

    @Test
    void platformLogin_hasItsOwnBuckets() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("/api/v1/auth/login", "ops@b.test", 1, "203.0.113.20");
        }
        assertThat(platformLogin("ops@b.test", "203.0.113.21").getStatus()).isEqualTo(200);
        assertThat(capacities).containsKeys("staff-login-ip", "staff-login-account", "platform-login-ip",
                "platform-login-account");
    }

    @Test
    void portalRoutes_haveTheirOwnBuckets() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("/api/v1/platform/auth/login", "p@b.test", 1, "203.0.113.30");
        }
        for (int i = 0; i < 5; i++) {
            assertThat(login("/api/v1/portal/auth/login", "p@b.test", 1, "203.0.113.31").getStatus()).isEqualTo(200);
        }
        assertThat(login("/api/v1/portal/auth/login", "P@b.test", 1, "203.0.113.32").getStatus()).isEqualTo(429);
        for (int i = 0; i < 10; i++) {
            assertThat(login("/api/v1/portal/auth/setup", "p@b.test", 1, "203.0.113.33").getStatus()).isEqualTo(200);
        }
        assertThat(login("/api/v1/portal/auth/setup", "p@b.test", 1, "203.0.113.33").getStatus()).isEqualTo(429);
        for (int i = 0; i < 5; i++) {
            assertThat(login("/api/v1/portal/auth/link", "q@b.test", 1, "203.0.113.35").getStatus()).isEqualTo(200);
        }
        assertThat(login("/api/v1/portal/auth/link", "Q@b.test", 1, "203.0.113.36").getStatus()).isEqualTo(429);
        assertThat(capacities).containsKeys("portal-link-ip", "portal-link-account");
        // Patients on one clinic's Wi-Fi share an address, and mistyped passwords count: as for sign-in.
        assertThat(capacities.get("portal-link-ip")).isEqualTo(capacities.get("portal-login-ip"));
        assertThat(capacities).containsKeys("portal-login-ip", "portal-login-account", "portal-setup-ip",
                "portal-refresh-ip", "portal-logout-ip");
        storeDown = true;
        assertThat(login("/api/v1/portal/auth/setup", "p@b.test", 1, "203.0.113.34").getStatus()).isEqualTo(503);
        assertThat(login("/api/v1/portal/auth/link", "r@b.test", 1, "203.0.113.34").getStatus()).isEqualTo(503);
        assertThat(login("/api/v1/portal/auth/refresh", "p@b.test", 1, "203.0.113.34").getStatus()).isEqualTo(200);
    }

    @Test
    void platformRefreshAndLogout_areLimitedPerIp() throws Exception {
        for (String path : new String[] {"/api/v1/platform/auth/refresh", "/api/v1/platform/auth/logout"}) {
            for (int i = 0; i < 60; i++) {
                assertThat(post(path, "", "203.0.113.40").getStatus()).isEqualTo(200);
            }
            assertThat(post(path, "", "203.0.113.40").getStatus()).isEqualTo(429);
        }
        assertThat(capacities).containsKeys("platform-refresh-ip", "platform-logout-ip");
    }

    @Test
    void acceptInvite_isLimited() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(post("/api/v1/auth/accept-invite", "{\"token\":\"t" + i + "\"}", "203.0.113.30").getStatus())
                    .isEqualTo(200);
        }
        assertThat(post("/api/v1/auth/accept-invite", "{\"token\":\"t\"}", "203.0.113.30").getStatus()).isEqualTo(429);
    }

    /** SER-8: 3 emails an hour to one person, and 10 requests in 10 minutes from one address. */
    @Test
    void forgotPassword_isLimitedPerAccount_andPerIp() throws Exception {
        String path = "/api/v1/auth/forgot-password";
        for (int i = 0; i < 3; i++) {
            assertThat(login(path, "a@b.test", 7, "203.0.113.5" + i).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse refused = login(path, "A@b.test", 7, "203.0.113.54");
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isEqualTo("3600");
        assertThat(login(path, "a@b.test", 8, "203.0.113.55").getStatus()).isEqualTo(200);
        // Signing in has its own allowance.
        assertThat(login("/api/v1/auth/login", "a@b.test", 7, "203.0.113.56").getStatus()).isEqualTo(200);

        for (int i = 0; i < 10; i++) {
            assertThat(login(path, "u" + i + "@b.test", 1, "203.0.113.57").getStatus()).isEqualTo(200);
        }
        assertThat(login(path, "fresh@b.test", 1, "203.0.113.57").getStatus()).isEqualTo(429);
        storeDown = true;
        assertThat(login(path, "down@b.test", 1, "203.0.113.58").getStatus()).isEqualTo(503);
    }

    /** The controller reads "7" as 7, so the limiter must too: quoting the number is no way around it. */
    @Test
    void aClinicNumberInQuotes_drawsOnTheSameBucket() throws Exception {
        for (String clinic : List.of("7", "\"7\"", "\" 07 \"")) {
            assertThat(post("/api/v1/auth/forgot-password", "{\"email\":\"q@b.test\",\"facility_id\":" + clinic + "}",
                    "203.0.113.60").getStatus()).as(clinic).isEqualTo(200);
        }
        assertThat(post("/api/v1/auth/forgot-password", "{\"email\":\"q@b.test\",\"facility_id\":\"7\"}",
                "203.0.113.61").getStatus()).isEqualTo(429);
    }

    /** The controller reads 7.5 and 7.0 as 7, so the limiter must too: a fraction is no way around it either. */
    @Test
    void aClinicNumberWithAFraction_drawsOnTheSameBucket() throws Exception {
        for (String clinic : List.of("7", "7.5", "7.0")) {
            assertThat(post("/api/v1/auth/forgot-password", "{\"email\":\"r@b.test\",\"facility_id\":" + clinic + "}",
                    "203.0.113.70").getStatus()).as(clinic).isEqualTo(200);
        }
        assertThat(post("/api/v1/auth/forgot-password", "{\"email\":\"r@b.test\",\"facility_id\":7.25}",
                "203.0.113.71").getStatus()).isEqualTo(429);
    }

    /** What is no clinic number is left to the controller, which refuses it. */
    @Test
    void aClinicNumberThatIsNone_isNoError() throws Exception {
        for (String clinic : List.of("99999999999999999999", "1e400", "true", "{}", "[7]", "null")) {
            assertThat(post("/api/v1/auth/forgot-password", "{\"email\":\"s@b.test\",\"facility_id\":" + clinic + "}",
                    "203.0.113.72").getStatus()).as(clinic).isEqualTo(200);
        }
    }

    @Test
    void resetPassword_isLimitedPerIp() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(post("/api/v1/auth/reset-password", "{\"token\":\"t" + i + "\"}", "203.0.113.62").getStatus())
                    .isEqualTo(200);
        }
        assertThat(post("/api/v1/auth/reset-password", "{\"token\":\"t\"}", "203.0.113.62").getStatus()).isEqualTo(429);
    }

    @Test
    void facilitySearch_isLimitedPerIp() throws Exception {
        for (int i = 0; i < 30; i++) {
            assertThat(post("/api/v1/facilities/search", "{\"name\":\"a\"}", "203.0.113.90").getStatus())
                    .isEqualTo(200);
        }
        assertThat(post("/api/v1/facilities/search", "{\"name\":\"a\"}", "203.0.113.90").getStatus()).isEqualTo(429);
    }

    /**
     * Spring decodes the path before it routes, so {@code /api/v1/auth/%6Cogin}
     * reaches the login controller. The limiter must see the same route, or
     * percent-encoding one letter would skip every bucket.
     */
    @Test
    void aPercentEncodedPath_drawsOnTheSameBuckets() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("/api/v1/auth/login", "enc@b.test", 1, "203.0.113.100");
        }
        for (String encoded : List.of("/api/v1/auth/%6Cogin", "/api/v1/auth/%6cogin", "/api/v1/%61uth/login")) {
            assertThat(login(encoded, "enc@b.test", 1, "203.0.113.101").getStatus()).as(encoded).isEqualTo(429);
        }

        for (int i = 0; i < 5; i++) {
            platformLogin("ops-enc@b.test", "203.0.113.102");
        }
        assertThat(post("/api/v1/platform/auth/%6Cogin", "{\"email\":\"ops-enc@b.test\",\"password\":\"p\"}",
                "203.0.113.103").getStatus()).isEqualTo(429);

        for (int i = 0; i < 10; i++) {
            post("/api/v1/auth/accept-invite", "{\"token\":\"t" + i + "\"}", "203.0.113.104");
        }
        assertThat(post("/api/v1/auth/%61ccept-invite", "{\"token\":\"t\"}", "203.0.113.104").getStatus())
                .isEqualTo(429);
    }

    @Test
    void oversizedBody_is413_notABypass() throws Exception {
        String big = "{\"email\":\"" + "x".repeat(9000) + "@b.test\",\"facility_id\":1}";
        MockHttpServletResponse response = post("/api/v1/auth/login", big, "203.0.113.40");

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("\"code\":\"PAYLOAD_TOO_LARGE\"");
    }

    @Test
    void storeDown_appliesFailMode() throws Exception {
        storeDown = true;
        MockHttpServletResponse login = login("/api/v1/auth/login", "a@b.test", 1, "203.0.113.50");
        assertThat(login.getStatus()).isEqualTo(503);
        assertThat(login.getContentAsString()).contains("RATE_LIMIT_UNAVAILABLE");

        // Refresh fails open: an outage must not sign everyone out.
        assertThat(post("/api/v1/auth/refresh", "", "203.0.113.50").getStatus()).isEqualTo(200);
    }

    @Test
    void theBodyIsStillReadableDownstream_andOtherRoutesPassUntouched() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        MockHttpServletRequest request = request("POST", "/api/v1/auth/login",
                "{\"email\":\"a@b.test\",\"password\":\"p\",\"facility_id\":3}", "203.0.113.60");
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8)));
        assertThat(seen.get()).contains("\"facility_id\":3");

        MockHttpServletRequest other = request("GET", "/api/v1/clinic/staff", "", "203.0.113.60");
        AtomicReference<Boolean> passed = new AtomicReference<>(false);
        filter.doFilter(other, new MockHttpServletResponse(), (req, res) -> passed.set(true));
        assertThat(passed.get()).isTrue();
        assertThat(used.keySet()).noneMatch(k -> k.contains("clinic"));
    }

    /** Never passed on uncounted: the controller could read what the limiter could not. */
    @Test
    void aBodyTheLimiterCannotRead_isLimitedByIp_andRefused() throws Exception {
        for (String body : List.of("{not json", "[]", "", "{\"email\":\"a@b.test\",\"email\":\"c@b.test\"}")) {
            MockHttpServletResponse refused = post("/api/v1/auth/login", body, "203.0.113.70");
            assertThat(refused.getStatus()).as(body).isEqualTo(400);
            assertThat(refused.getContentAsString()).contains("\"code\":\"MALFORMED_REQUEST\"");
        }
        assertThat(used).containsValue(4);
        assertThat(used.keySet()).allMatch(k -> k.startsWith("staff-login-ip|"));
    }

    /** An address that is refused spends nothing more of the accounts it names. */
    @Test
    void anAddressOverItsLimit_doesNotSpendTheAccount() throws Exception {
        for (int i = 0; i < 60; i++) {
            login("/api/v1/auth/login", "u" + i + "@b.test", 1, "203.0.113.71");
        }
        for (int i = 0; i < 6; i++) {
            assertThat(login("/api/v1/auth/login", "victim@b.test", 1, "203.0.113.71").getStatus()).isEqualTo(429);
        }
        assertThat(login("/api/v1/auth/login", "victim@b.test", 1, "203.0.113.72").getStatus()).isEqualTo(200);
    }

    @Test
    void theAccountKeyIsAnHmac_notTheEmail() throws Exception {
        login("/api/v1/auth/login", "secret-person@b.test", 1, "203.0.113.80");
        assertThat(used.keySet()).noneMatch(k -> k.contains("secret-person"));
    }

    private MockHttpServletResponse login(String path, String email, long facilityId, String ip) throws Exception {
        return post(path, "{\"email\":\"" + email + "\",\"password\":\"p\",\"facility_id\":" + facilityId + "}", ip);
    }

    private MockHttpServletResponse platformLogin(String email, String ip) throws Exception {
        return post("/api/v1/platform/auth/login", "{\"email\":\"" + email + "\",\"password\":\"p\"}", ip);
    }

    private MockHttpServletResponse post(String path, String body, String ip) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain ok = (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(200);
        filter.doFilter(request("POST", path, body, ip), response, (req, res) -> accountFilter.doFilter(req, res, ok));
        return response;
    }

    private static MockHttpServletRequest request(String method, String path, String body, String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(ip);
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @SuppressWarnings("unused")
    private static Duration minute() {
        return Duration.ofMinutes(1);
    }
}
