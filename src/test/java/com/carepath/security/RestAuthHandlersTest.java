package com.carepath.security;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.web.HealthController;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * With no JWT filter wired in A0, an anonymous request to a protected path is
 * refused by the entry point, and an authenticated caller of the wrong realm by
 * the denied handler. Both render the {@code ErrorResponse} shape with a code
 * that is always set and a fixed message.
 */
@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
// The chains need SessionRevalidator and RateLimitPolicy (A2), which need beans this
// slice does not load. These tests authenticate with @WithMockUser, never a bearer
// token, and a mocked policy limits no route, so neither filter acts here.
@MockitoBean(types = {SessionRevalidator.class, RateLimitPolicy.class})
class RestAuthHandlersTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("an anonymous request to a protected path is 401 UNAUTHORIZED with the ErrorResponse body")
    void anonymousIs401WithErrorResponse() throws Exception {
        mockMvc.perform(get("/api/v1/patients/anything"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("Authentication is required to access this resource"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.fieldErrors").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "DOCTOR")
    @DisplayName("a staff caller on the portal realm is 403 FORBIDDEN with the ErrorResponse body")
    void wrongRealmIs403WithErrorResponse() throws Exception {
        mockMvc.perform(get("/api/v1/portal/me"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("You do not have permission to perform this action"));
    }

    @Test
    @WithMockUser(roles = "DOCTOR")
    @DisplayName("a staff caller on the platform realm is 403 FORBIDDEN")
    void staffOnPlatformIs403() throws Exception {
        mockMvc.perform(get("/api/v1/platform/anything"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("the portal and platform realms refuse anonymous callers with 401")
    void portalAndPlatformAreProtected() throws Exception {
        mockMvc.perform(get("/api/v1/portal/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/platform/anything")).andExpect(status().isUnauthorized());
    }
}
