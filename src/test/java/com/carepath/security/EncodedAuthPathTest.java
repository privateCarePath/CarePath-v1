package com.carepath.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;

import com.carepath.security.TurnstileVerifier.Verdict;
import com.carepath.service.AuthService;
import com.carepath.service.IssuedSession;
import com.carepath.service.RefreshTokenService;
import com.carepath.web.AuthController;
import com.carepath.web.dto.AuthResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A sign-in path with one letter percent-encoded ({@code /api/v1/auth/%6Cogin})
 * reaches the real login controller, because Spring decodes the path before it
 * routes. The filters that guard the sign-in must therefore recognise it too, or
 * encoding a letter would walk past them. A web slice with the real security
 * chains and the real controller; the services behind it are mocks.
 */
@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class, RefreshTokenService.class})
@TestPropertySource(properties = "carepath.security.turnstile.enabled=true")
class EncodedAuthPathTest {

    private static final URI ENCODED_LOGIN = URI.create("/api/v1/auth/%6Cogin");
    private static final String BODY = "{\"email\":\"a@b.test\",\"password\":\"pw\",\"facility_id\":1}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TurnstileVerifier verifier;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private RefreshCookie refreshCookie;

    /** The premise: the encoded path is the login route, not a 404. */
    @Test
    void anEncodedLoginPath_reachesTheLoginController() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.passed());
        when(authService.login(any())).thenReturn(new IssuedSession<>(new AuthResponse("t", 900, null), "r"));
        when(refreshCookie.issue(any())).thenReturn(ResponseCookie.from(RefreshCookie.NAME, "r").build());

        mockMvc.perform(post(ENCODED_LOGIN).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        verify(authService).login(any());
    }

    @Test
    void anEncodedLoginPath_isChallengedBeforeTheController() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.failed(List.of("missing-token")));

        mockMvc.perform(post(ENCODED_LOGIN).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CHALLENGE_FAILED"));

        verify(authService, never()).login(any());
    }
}
