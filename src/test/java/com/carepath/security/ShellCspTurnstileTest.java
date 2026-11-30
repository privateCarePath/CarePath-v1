package com.carepath.security;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carepath.web.HealthController;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The SPA shell's CSP admits Cloudflare Turnstile only when Turnstile is on, only in
 * {@code script-src} and {@code frame-src}, and never on an API response (carry A2,
 * "Turnstile vs. the new frontend", part 1).
 */
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class ShellCspTurnstileTest {

    private static final String ORIGIN = "https://challenges.cloudflare.com";

    @Test
    void off_isTheSelfOnlyShellPolicy() {
        String csp = SecurityConfig.shellContentSecurityPolicy(false);

        assertThat(csp).isEqualTo(SecurityConfig.SHELL_CONTENT_SECURITY_POLICY)
                .doesNotContain("cloudflare").doesNotContain("frame-src")
                .contains("script-src 'self';");
    }

    @Test
    void on_admitsTheWidgetOriginToScriptAndFrameSourcesOnly() {
        String csp = SecurityConfig.shellContentSecurityPolicy(true);

        assertThat(csp).contains("script-src 'self' " + ORIGIN + ";")
                .contains("frame-src 'self' " + ORIGIN + ";")
                .contains("connect-src 'self';")
                .contains("frame-ancestors 'none'")
                .contains("object-src 'none'");
        assertThat(csp.split(ORIGIN, -1)).as("the origin appears exactly twice").hasSize(3);
        assertThat(csp.replace("style-src-attr 'unsafe-inline'", "")).doesNotContain("unsafe-inline");
        assertThat(csp).doesNotContain("unsafe-eval").doesNotContain("*");
    }

    @Test
    void on_isExactlyTheFrontendsPreviewPolicy() {
        // The same literal is asserted in frontend/src/turnstile.test.tsx (shellContentSecurityPolicy(true)),
        // which `npm run preview` serves: change both together.
        assertThat(SecurityConfig.shellContentSecurityPolicy(true)).isEqualTo(
                "default-src 'self'; script-src 'self' https://challenges.cloudflare.com; style-src 'self'; "
                + "style-src-elem 'self'; style-src-attr 'unsafe-inline'; img-src 'self' data:; font-src 'self'; "
                + "connect-src 'self'; frame-src 'self' https://challenges.cloudflare.com; object-src 'none'; "
                + "base-uri 'self'; form-action 'self'; frame-ancestors 'none'");
    }

    @Test
    void on_changesNothingElseInThePolicy() {
        String on = SecurityConfig.shellContentSecurityPolicy(true)
                .replace(" " + ORIGIN, "")
                .replace("frame-src 'self'; ", "");

        assertThat(on).isEqualTo(SecurityConfig.SHELL_CONTENT_SECURITY_POLICY);
    }

    @Nested
    @WebMvcTest(controllers = HealthController.class, properties = "carepath.security.turnstile.enabled=true")
    @Import(SecurityConfig.class)
    class WhenTurnstileIsOn {

        @Autowired
        private MockMvc mockMvc;

        @Test
        void theShellDocumentsAdmitTheWidget() throws Exception {
            for (String path : new String[] {"/", "/index.html"}) {
                MockHttpServletResponse response = mockMvc.perform(get(path)).andReturn().getResponse();

                assertThat(response.getHeaders("Content-Security-Policy")).as(path).hasSize(1);
                assertThat(response.getHeader("Content-Security-Policy")).as(path)
                        .isEqualTo(SecurityConfig.shellContentSecurityPolicy(true));
            }
        }

        @Test
        void anApiResponseStillAdmitsNoThirdPartyOrigin() throws Exception {
            MockHttpServletResponse response = mockMvc.perform(get("/api/v1/health")).andReturn().getResponse();

            assertThat(response.getHeader("Content-Security-Policy"))
                    .doesNotContain("cloudflare")
                    .contains("script-src 'self';");
        }
    }

    @Nested
    @WebMvcTest(controllers = HealthController.class)
    @Import(SecurityConfig.class)
    class WhenTurnstileIsOff {

        @Autowired
        private MockMvc mockMvc;

        @Test
        void theShellDocumentsKeepTheSelfOnlyPolicy() throws Exception {
            MockHttpServletResponse response = mockMvc.perform(get("/")).andReturn().getResponse();

            assertThat(response.getHeader("Content-Security-Policy"))
                    .isEqualTo(SecurityConfig.SHELL_CONTENT_SECURITY_POLICY);
        }
    }
}
