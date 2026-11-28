package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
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
}
