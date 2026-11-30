package com.carepath.security;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;

import com.carepath.web.HealthController;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** CORS admits only the exact configured origins, never a wildcard. */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "carepath.security.cors.allowed-origins=https://app.carepath.example")
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class CorsPolicyTest {

    private static final String ORIGIN = "https://app.carepath.example";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("the exact configured origin is echoed, with credentials, never a wildcard")
    void configuredOriginIsAllowed() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/health").header("Origin", ORIGIN))
                .andReturn().getResponse();
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
    }

    @Test
    @DisplayName("any other origin gets no CORS headers")
    void otherOriginIsRefused() throws Exception {
        MockHttpServletResponse response = mockMvc
                .perform(get("/api/v1/health").header("Origin", "https://evil.example"))
                .andReturn().getResponse();
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
    }
}
