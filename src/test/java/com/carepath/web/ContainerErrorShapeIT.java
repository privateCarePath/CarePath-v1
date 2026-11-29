package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.carepath.security.RateLimitUnavailableException;
import com.carepath.support.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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

    private void assertShape(HttpResponse<String> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("code").asText()).isEqualTo(code);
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
        for (String header : new String[] {"Strict-Transport-Security", "X-Frame-Options",
                "X-Content-Type-Options", "Referrer-Policy", "Content-Security-Policy"}) {
            assertThat(response.headers().firstValue(header)).as(header).isEmpty();
        }
    }
}
