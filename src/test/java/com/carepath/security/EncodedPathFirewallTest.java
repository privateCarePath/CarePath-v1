package com.carepath.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;

import com.carepath.service.IssuedPlatformSession;
import com.carepath.service.PlatformAuthService;
import com.carepath.service.PlatformSessionService;
import com.carepath.web.dto.PlatformAdminAuthResponse;
import com.carepath.web.HealthController;
import com.carepath.web.PlatformAuthController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * No route takes a percent-encoded path. Spring decodes the path before it
 * routes, so {@code /api/v1/%70latform/auth/login} would otherwise reach the
 * platform sign-in under a spelling that an edge rule on {@code /api/v1/platform}
 * (Cloudflare Access) might not recognise. Every path here is plain ASCII with
 * numeric ids, so a client never needs to encode one. Query strings are not
 * affected. {@code URI}s are passed so MockMvc sends each path as written.
 */
@WebMvcTest(controllers = {HealthController.class, PlatformAuthController.class})
@Import({SecurityConfig.class, PlatformRefreshCookie.class})
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class, PlatformSessionService.class})
class EncodedPathFirewallTest {

    private static final String PLATFORM_LOGIN = "{\"email\":\"ops@b.test\",\"password\":\"pw\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PlatformAuthService platformAuthService;

    @Test
    void anEncodedPlatformSignInPath_isRefused_beforeTheController() throws Exception {
        mockMvc.perform(post(URI.create("/api/v1/%70latform/auth/login"))
                        .contentType(MediaType.APPLICATION_JSON).content(PLATFORM_LOGIN))
                .andExpect(status().isBadRequest());

        verify(platformAuthService, never()).login(any(), any());
    }

    @Test
    void anEncodedPath_isRefused_onAPublicRouteToo() throws Exception {
        mockMvc.perform(get(URI.create("/api/v1/%68ealth"))).andExpect(status().isBadRequest());
    }

    @Test
    void thePlainPath_andAnEncodedQueryString_stillPass() throws Exception {
        org.mockito.Mockito.when(platformAuthService.login("ops@b.test", "pw")).thenReturn(new IssuedPlatformSession<>(
                new PlatformAdminAuthResponse("t", 900), "raw", java.time.OffsetDateTime.now().plusMinutes(30)));
        mockMvc.perform(get(URI.create("/api/v1/health?probe=%41"))).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/platform/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(PLATFORM_LOGIN))
                .andExpect(status().isOk());
        verify(platformAuthService).login("ops@b.test", "pw");
    }
}
