package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.carepath.security.TurnstileVerifier.Verdict;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Which requests are challenged, what reaches the verifier, and what a refusal
 * looks like. The verifier itself is covered by {@link SiteverifyTurnstileVerifierTest}.
 */
class TurnstileFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final TurnstileVerifier verifier = mock(TurnstileVerifier.class);

    private TurnstileFilter filter(boolean enabled) {
        return new TurnstileFilter(verifier, new ClientAddressResolver(), objectMapper, enabled);
    }

    private static MockHttpServletRequest post(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr("203.0.113.7");
        return request;
    }

    @Test
    void everyChallengedForm_sendsItsTokenVisitorAddressAndOwnAction_toTheVerifier() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.passed());

        TurnstileFilter.ACTIONS.forEach((path, action) -> {
            MockHttpServletRequest request = post(path);
            request.addHeader(TurnstileFilter.TOKEN_HEADER, "token-" + action);
            MockFilterChain chain = new MockFilterChain();
            try {
                filter(true).doFilter(request, new MockHttpServletResponse(), chain);
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
            verify(verifier).verify("token-" + action, "203.0.113.7", action);
            assertThat(chain.getRequest()).as(path + " must reach the controller").isNotNull();
        });
    }

    @Test
    void theChallengedFormsAreExactlyThePublicSignInAndSignUpPosts() {
        // A2: the staff and platform sign-ins and invite acceptance. A7: portal sign-in,
        // setup and adding a clinic. Staff asking for a password link and using it.
        assertThat(TurnstileFilter.ACTIONS).containsOnlyKeys(
                "/api/v1/auth/login", "/api/v1/platform/auth/login", "/api/v1/auth/accept-invite",
                "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password",
                "/api/v1/portal/auth/login", "/api/v1/portal/auth/setup", "/api/v1/portal/auth/link");
        // Widget actions: at most 32 characters of [A-Za-z0-9_-].
        assertThat(TurnstileFilter.ACTIONS.values()).allMatch(a -> a.matches("[A-Za-z0-9_-]{1,32}"));
    }

    @Test
    void aFailedChallenge_is403WithTheStructuredError_andNeverReachesTheController() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.failed(List.of("invalid-input-response")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(true).doFilter(post("/api/v1/auth/login"), response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.path("code").asText()).isEqualTo("CHALLENGE_FAILED");
        assertThat(body.path("status").asInt()).isEqualTo(403);
        assertThat(response.getContentAsString()).doesNotContain("invalid-input-response");
        assertThat(chain.getRequest()).isNull();
    }

    /**
     * The firewall refuses a {@code %} in the path before this filter runs, but
     * Spring routes on the decoded path, so if that rule is ever loosened an
     * encoded sign-in must still be challenged here rather than walk past.
     */
    @Test
    void aPercentEncodedSignInPath_isChallengedLikeThePlainPath() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.failed(List.of("missing-token")));

        for (String path : List.of("/api/v1/auth/%6Cogin", "/api/v1/%61uth/login", "/api/v1/auth/%61ccept-invite",
                "/api/v1/platform/auth/%6Cogin")) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter(true).doFilter(post(path), response, chain);

            assertThat(response.getStatus()).as(path).isEqualTo(403);
            assertThat(chain.getRequest()).as(path + " must not reach the controller").isNull();
        }
    }

    @Test
    void anUnavailableVerifier_failsClosedWith503() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.unavailable(List.of("siteverify-http-502")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(true).doFilter(post("/api/v1/auth/accept-invite"), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(objectMapper.readTree(response.getContentAsString()).path("code").asText())
                .isEqualTo("CHALLENGE_UNAVAILABLE");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void otherEndpoints_otherMethods_andADisabledFilter_areNeverChallenged() throws Exception {
        for (MockHttpServletRequest request : List.of(
                post("/api/v1/auth/refresh"),
                post("/api/v1/facilities/search"),
                post("/api/v1/persons/preview"),
                new MockHttpServletRequest("GET", "/api/v1/auth/login"),
                new MockHttpServletRequest("OPTIONS", "/api/v1/auth/login"))) {
            MockFilterChain chain = new MockFilterChain();
            filter(true).doFilter(request, new MockHttpServletResponse(), chain);
            assertThat(chain.getRequest()).as(request.getMethod() + " " + request.getRequestURI()).isNotNull();
        }

        MockFilterChain chain = new MockFilterChain();
        filter(false).doFilter(post("/api/v1/auth/login"), new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();

        verify(verifier, never()).verify(any(), any(), any());
    }
}
