package eg.wmsolutions.hospital.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LoginRateLimitFilterTest {
    private final LoginRateLimitFilter filter = new LoginRateLimitFilter(new SecurityProperties("x".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(12), Duration.ofMinutes(30), 5, Duration.ofMinutes(15), true, List.of(), 2, 2, 3));

    private int call(String method, String uri, String session) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr("41.33.1.1"); // the whole hospital behind one address
        if (session != null) {
            req.setCookies(new Cookie(AuthCookies.ACCESS, session));
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    @Test
    void eachSignedInPersonHasTheirOwnAllowance() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(call("GET", "/api/v1/wards", "nurse-a")).isEqualTo(200);
        }
        assertThat(call("GET", "/api/v1/wards", "nurse-a")).isEqualTo(429);
        assertThat(call("GET", "/api/v1/wards", "nurse-b")).isEqualTo(200); // same IP, other person: not affected
    }

    @Test
    void loginAttemptsAreCountedPerAddress() throws Exception {
        assertThat(call("POST", "/api/v1/auth/login", null)).isEqualTo(200);
        assertThat(call("POST", "/api/v1/auth/login", null)).isEqualTo(200);
        assertThat(call("POST", "/api/v1/auth/login", null)).isEqualTo(429);
        assertThat(call("GET", "/api/v1/auth/csrf", null)).isEqualTo(200); // separate pool
    }
}
