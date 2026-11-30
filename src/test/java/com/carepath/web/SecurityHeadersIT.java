package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Browser-facing response headers (audit finding L6): a Permissions-Policy on
 * every response; no {@code 'unsafe-inline'} style anywhere in the API's policy;
 * and on the SPA shell's own documents, inline style <em>attributes</em> only —
 * never an injected {@code <style>} element.
 */
@AutoConfigureMockMvc
class SecurityHeadersIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void anApiResponse_hasAStrictPolicy_andAPermissionsPolicy() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/health")).andReturn().getResponse();

        String csp = response.getHeader("Content-Security-Policy");
        assertThat(csp).contains("style-src 'self'").doesNotContain("unsafe-inline")
                .contains("frame-ancestors 'none'").contains("object-src 'none'");
        assertThat(response.getHeaders("Content-Security-Policy")).hasSize(1);
        assertThat(response.getHeader("Permissions-Policy"))
                .contains("camera=()").contains("microphone=()").contains("geolocation=()");
    }

    @Test
    void theShellDocuments_allowInlineStyleAttributes_butNotInlineStyleElements() throws Exception {
        for (String path : new String[] {"/", "/index.html"}) {
            MockHttpServletResponse response = mockMvc.perform(get(path)).andReturn().getResponse();

            assertThat(response.getHeaders("Content-Security-Policy")).as(path).hasSize(1);
            String csp = response.getHeader("Content-Security-Policy");
            assertThat(csp).as(path)
                    .contains("style-src-attr 'unsafe-inline'")
                    .contains("style-src-elem 'self';")
                    .contains("style-src 'self';")
                    .contains("script-src 'self';");
            assertThat(csp.replace("style-src-attr 'unsafe-inline'", "")).as(path).doesNotContain("unsafe-inline");
            assertThat(response.getHeader("Permissions-Policy")).as(path).contains("camera=()");
        }
    }

    private static void assertBaselineHeaders(MockHttpServletResponse response, String what) {
        assertThat(response.getHeader("Strict-Transport-Security")).as(what + " HSTS").contains("max-age=");
        assertThat(response.getHeader("X-Frame-Options")).as(what + " X-Frame-Options").isEqualTo("DENY");
        assertThat(response.getHeader("X-Content-Type-Options")).as(what + " nosniff").isEqualTo("nosniff");
        assertThat(response.getHeader("Referrer-Policy")).as(what + " Referrer-Policy").isEqualTo("no-referrer");
        assertThat(response.getHeader("Content-Security-Policy")).as(what + " CSP").isNotBlank();
    }

    @Test
    void health_carriesTheBaselineSecurityHeaders() throws Exception {
        assertBaselineHeaders(mockMvc.perform(get("/api/v1/health").secure(true)).andReturn().getResponse(), "health");
    }

    @Test
    void anAnonymous401_carriesTheBaselineSecurityHeaders() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/there-is-no-such-route").secure(true))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertBaselineHeaders(response, "401");
    }

    /**
     * MockMvc has no container error dispatch: this is an unmapped route answered in
     * MockMvc. The real error-dispatch case is ContainerErrorShapeIT (A0 carry rename).
     */
    @Test
    @WithMockUser(roles = "DOCTOR")
    void a404ForAnUnmappedRoute_inMockMvc_carriesTheBaselineSecurityHeaders() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/there-is-no-such-route").secure(true))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(404);
        assertBaselineHeaders(response, "404");
    }
}
