package com.carepath.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

/** The actuator chain: health is open (UP/DOWN only), everything else needs HTTP Basic. */
@AutoConfigureMockMvc
class ActuatorSecurityIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("health is public, shows no components, and Redis is not part of it")
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    @DisplayName("info requires HTTP Basic")
    void infoRequiresBasic() throws Exception {
        mockMvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/info").with(httpBasic("carepath-monitor", "wrong")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/info").with(httpBasic("carepath-monitor", "test-management-password")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("an endpoint that is not exposed stays unreachable even with credentials")
    void unexposedEndpointIsNotReachable() throws Exception {
        mockMvc.perform(get("/actuator/env").with(httpBasic("carepath-monitor", "test-management-password")))
                // Not exposed, so not an actuator endpoint: the request falls to the staff
                // chain and is refused there (401), never served.
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("an unauthenticated write to an actuator path is refused")
    void writeIsRefused() throws Exception {
        mockMvc.perform(post("/actuator/loggers/ROOT")).andExpect(status().isUnauthorized());
    }
}
