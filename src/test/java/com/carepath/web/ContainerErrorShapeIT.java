package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.security.RateLimitUnavailableException;
import com.carepath.support.StaffFixtures;
import org.springframework.jdbc.core.JdbcTemplate;
import com.carepath.support.IntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.context.annotation.Import;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A failure that never reaches the advice (a {@code sendError} or an exception
 * from a servlet filter, ahead of Spring MVC) is rendered by the container's
 * {@code /error} fallback. That fallback must use the same {@code ErrorResponse}
 * shape: a code always set, no {@code path}, and nothing from the request URI or
 * the servlet error message. A real HTTP client over a real socket.
 */
@ExtendWith(OutputCaptureExtension.class)
@Import(ContainerErrorShapeIT.FailingFilterConfig.class)
class ContainerErrorShapeIT extends IntegrationTest {

    private static final String MARKER = "29001011234567";
    private static final String PREFIX = "/api/v1/error-probe-container/";

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService jwtService;

    @TestConfiguration
    static class FailingFilterConfig {
        @Bean
        FilterRegistrationBean<OncePerRequestFilter> failingFilter() {
            FilterRegistrationBean<OncePerRequestFilter> bean = new FilterRegistrationBean<>(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                FilterChain chain) throws ServletException, IOException {
                    if ("rate-limit".equals(request.getParameter("throw"))) {
                        throw new ServletException("wrapped",
                                new RateLimitUnavailableException());
                    }
                    String status = request.getParameter("status");
                    if (status == null) {
                        throw new IllegalStateException("filter failed for " + request.getRequestURI());
                    }
                    response.sendError(Integer.parseInt(status), "message " + request.getRequestURI());
                }
            });
            bean.addUrlPatterns(PREFIX + "*");
            bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return bean;
        }
    }

    private HttpResponse<String> get(String pathAndQuery) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private record Answer(int statusCode, String body) {
    }

    private void assertShape(HttpResponse<String> response, int status, String code) throws Exception {
        assertShape(new Answer(response.statusCode(), response.body()), status, code);
    }

    private void assertShape(Answer response, int status, String code) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("code").asString()).isEqualTo(code);
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.hasNonNull("message")).isTrue();
        assertThat(body.has("timestamp")).isTrue();
        assertThat(body.has("path")).as("no path key").isFalse();
        assertThat(response.body()).doesNotContain(MARKER).doesNotContain("api/v1");
    }

    @Test
    void sendErrorIsRenderedInTheErrorResponseShape(CapturedOutput output) throws Exception {
        assertShape(get(PREFIX + MARKER + "?status=400"), 400, "MALFORMED_REQUEST");
        assertShape(get(PREFIX + MARKER + "?status=404"), 404, "NOT_FOUND");
        assertShape(get(PREFIX + MARKER + "?status=429"), 429, "RATE_LIMITED");
        assertShape(get(PREFIX + MARKER + "?status=422"), 422, "MALFORMED_REQUEST");
        assertShape(get(PREFIX + MARKER + "?status=502"), 502, "INTERNAL_ERROR");
        assertThat(output.getAll()).doesNotContain(MARKER);
    }

    @Test
    void anExceptionFromAFilterIsRenderedInTheErrorResponseShape(CapturedOutput output) throws Exception {
        HttpResponse<String> response = get(PREFIX + MARKER);
        assertShape(response, 500, "INTERNAL_ERROR");
        assertThat(response.body()).doesNotContain("filter failed");
    }

    @Test
    void aFailClosedRateLimitFromAFilterIsRenderedAs503RateLimitUnavailable(CapturedOutput output) throws Exception {
        HttpResponse<String> response = get(PREFIX + MARKER + "?throw=rate-limit");
        assertShape(response, 503, "RATE_LIMIT_UNAVAILABLE");
        assertThat(response.body()).doesNotContain("Rate limiting is unavailable").doesNotContain("wrapped");
        assertThat(output.getAll()).doesNotContain(MARKER);
        // A0 carry: the container path logs that it answered 503, with no request detail.
        assertThat(output.getAll()).contains("Rate limiting unavailable inside a servlet filter; answered 503");
    }

    /**
     * Positive control (A0 carry): a request that reaches the security chain and ends
     * in the container's error dispatch (an unmapped route, real socket, real bearer
     * token) carries the browser security headers. HSTS is not asserted: Spring
     * writes it only on secure requests, and this socket is plain http.
     */
    @Test
    void anErrorDispatchedAfterTheChain_carriesTheSecurityHeaders() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        StaffFixtures.Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        String token = jwtService.issueStaff(nurse.userId(), nurse.facilityId(), nurse.personId(), Set.of(StaffType.NURSE), 0);

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/there-is-no-such-route"))
                        .header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(404);
        for (String header : new String[] {"X-Frame-Options", "X-Content-Type-Options", "Referrer-Policy",
                "Content-Security-Policy"}) {
            assertThat(response.headers().firstValue(header)).as(header).isPresent();
        }
    }

    /** Tomcat 11 throws when it reads such an address; the versions before dropped the value without a word. */
    @Test
    void anAddressWithABrokenValue_is400_andNoErrorInTheLog(CapturedOutput output) throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        StaffFixtures.Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        String token = jwtService.issueStaff(nurse.userId(), nurse.facilityId(), nurse.personId(), Set.of(StaffType.NURSE), 0);
        String tooMany = "a=1&".repeat(1_001);

        for (String query : new String[] {"q=" + MARKER + "%zz", "q=" + MARKER + "%", "q=Mona&" + MARKER + "=%f", tooMany}) {
            assertShape(getAsWritten("/api/v1/patients/search?" + query, token), 400, "MALFORMED_REQUEST");
        }
        assertThat(output.getAll()).doesNotContain(MARKER).doesNotContain("Unhandled exception");
    }

    /** {@link URI} refuses a broken address, so it goes over a plain socket. */
    private Answer getAsWritten(String address, String token) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + address + " HTTP/1.0\r\nHost: localhost\r\nAuthorization: Bearer "
                    + token + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String[] answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    .split("\r\n\r\n", 2);
            return new Answer(Integer.parseInt(answer[0].split(" ")[1]), answer[1]);
        }
    }

    /**
     * DOCUMENTED GAP: an error raised by a filter that runs before the security chain
     * (here HIGHEST_PRECEDENCE) is rendered by the /error dispatch, and that dispatch is
     * not covered by the security header writers, so the response carries none of the
     * browser security headers. Header writing is deliberately not moved; this pins the
     * current behaviour so a change is noticed. Only error paths are affected: every
     * request that reaches the chain (SecurityHeadersIT) has the headers.
     */
    @Test
    void preChainErrorsCarryNoSecurityHeaders_documentedGap() throws Exception {
        HttpResponse<String> response = get(PREFIX + MARKER);
        assertShape(response, 500, "INTERNAL_ERROR");
        // HSTS is not listed: over plain http it is absent everywhere, so it would prove nothing.
        for (String header : new String[] {"X-Frame-Options", "X-Content-Type-Options", "Referrer-Policy",
                "Content-Security-Policy"}) {
            assertThat(response.headers().firstValue(header)).as(header).isEmpty();
        }
    }
}
