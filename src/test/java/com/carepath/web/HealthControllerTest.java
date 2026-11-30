package com.carepath.web;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.carepath.security.RateLimitPolicy;
import com.carepath.security.SessionRevalidator;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Web-slice test (no database) verifying the liveness endpoint answers 200.
 * The security config is imported so the permit-all rule for {@code /api/v1/health}
 * is exercised.
 */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthReturns200AndUp() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
