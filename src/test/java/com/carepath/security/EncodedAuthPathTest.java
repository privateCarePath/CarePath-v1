package com.carepath.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;

import com.carepath.security.TurnstileVerifier.Verdict;
import com.carepath.service.AuthService;
import com.carepath.service.MyAccountService;
import com.carepath.service.PasswordResetService;
import com.carepath.service.RefreshTokenService;
import com.carepath.web.AuthController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A sign-in path with one letter percent-encoded ({@code /api/v1/auth/%6Cogin})
 * would reach the real login controller, because Spring decodes the path before
 * it routes. The firewall refuses any {@code %} in the path, so it is turned away
 * before the challenge, the rate limit or the controller see it. A web slice with
 * the real security chains and the real controller; the services behind it are
 * mocks.
 */
@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class, RefreshTokenService.class,
        RefreshCookie.class, MyAccountService.class, PasswordResetService.class})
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

    /** Even with a passing challenge, the encoded spelling never signs anyone in. */
    @Test
    void anEncodedLoginPath_isRefusedBeforeTheChallengeAndTheController() throws Exception {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.passed());

        mockMvc.perform(post(ENCODED_LOGIN).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());

        verify(verifier, never()).verify(any(), any(), any());
        verify(authService, never()).login(any());
    }
}
