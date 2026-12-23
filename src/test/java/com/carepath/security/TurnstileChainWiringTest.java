package com.carepath.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;

import com.carepath.security.TurnstileVerifier.Verdict;
import com.carepath.web.HealthController;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The Turnstile filter is in the staff, platform and portal chains, and a browser on
 * another origin may send its token. A web
 * slice: the rules live in the chains, so this runs without a database.
 */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
@TestPropertySource(properties = {
        "carepath.security.turnstile.enabled=true",
        "carepath.security.cors.allowed-origins=https://app.carepath.example"})
class TurnstileChainWiringTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TurnstileVerifier verifier;

    @Test
    void eachChainRefusesItsSignInWithoutAPassingChallenge() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.failed(List.of("missing-token")));

        for (String path : List.of("/api/v1/auth/login", "/api/v1/auth/accept-invite",
                "/api/v1/platform/auth/login", "/api/v1/portal/auth/login", "/api/v1/portal/auth/setup",
                "/api/v1/portal/auth/link")) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CHALLENGE_FAILED"));
        }
    }

    /**
     * Spring decodes the path before it routes, so a sign-in with one letter
     * percent-encoded would reach its controller. The firewall refuses any
     * {@code %} in the path first, so it never gets as far as the challenge (the
     * filter's own check is in {@link TurnstileFilterTest}). A {@code URI} is
     * passed so MockMvc sends the path as written instead of encoding the
     * {@code %} again.
     */
    @Test
    void aPercentEncodedSignInPath_isRefusedBeforeTheChallenge() throws Exception {
        for (String path : List.of("/api/v1/auth/%6Cogin", "/api/v1/%61uth/login", "/api/v1/auth/%61ccept-invite",
                "/api/v1/platform/auth/%6Cogin", "/api/v1/portal/auth/%73etup")) {
            mockMvc.perform(post(URI.create(path)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }

        verify(verifier, never()).verify(any(), any(), any());
    }

    @Test
    void aPassingChallenge_isLetThrough_withTheTokenFromTheHeader() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.passed());

        // No auth controller in this slice, so a request that gets past every
        // filter ends in 404 — anything but the challenge's 403 is the point.
        mockMvc.perform(post("/api/v1/auth/accept-invite")
                        .header(TurnstileFilter.TOKEN_HEADER, "the-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@b.c\"}"))
                .andExpect(status().is(Matchers.not(403)));

        verify(verifier).verify(eq("the-token"), any(), eq("accept-invite"));
    }

    @Test
    void thePortalFormsCarryTheirOwnActions() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.passed());
        for (String form : List.of("login", "setup", "link")) {
            mockMvc.perform(post("/api/v1/portal/auth/" + form).header(TurnstileFilter.TOKEN_HEADER, "t-" + form)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().is(Matchers.not(403)));
            verify(verifier).verify(eq("t-" + form), any(), eq("portal-" + form));
        }
    }

    @Test
    void aCrossOriginFrontend_mayCarryTheTokenHeader() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header("Origin", "https://app.carepath.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-turnstile-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Headers",
                        Matchers.containsStringIgnoringCase("X-Turnstile-Token")));
    }
}
