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

/** An empty origin list means no browser origin is permitted: no CORS headers at all. */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "carepath.security.cors.allowed-origins=")
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class CorsEmptyOriginsTest {

    private static final String ORIGIN = "https://app.carepath.example";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("no CORS headers are emitted for any origin")
    void emptyMeansNoCorsHeaders() throws Exception {
        MockHttpServletResponse simple = mockMvc.perform(get("/api/v1/health").header("Origin", ORIGIN))
                .andReturn().getResponse();
        assertThat(simple.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(simple.getHeader("Access-Control-Allow-Credentials")).isNull();

        MockHttpServletResponse preflight = mockMvc.perform(options("/api/v1/health")
                        .header("Origin", ORIGIN)
                        .header("Access-Control-Request-Method", "GET"))
                .andReturn().getResponse();
        assertThat(preflight.getHeader("Access-Control-Allow-Origin")).isNull();
    }
}
