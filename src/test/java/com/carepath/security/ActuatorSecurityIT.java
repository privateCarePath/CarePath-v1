package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;

import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.json.JsonCompareMode;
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

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/", "/actuator/info/", "/actuator/prometheus/",
            "/actuator//info", "/actuator/env/", "/actuator/health/db"})
    @DisplayName("the list of endpoints, and a path with a slash more, give nothing without the password")
    void actuatorPathsWithASlash_giveNothing(String path) throws Exception {
        var answer = mockMvc.perform(get(URI.create(path))).andReturn().getResponse();
        assertThat(answer.getStatus()).as(path).isIn(400, 401, 403, 404);
        assertThat(answer.getContentAsString()).doesNotContain("_links", "jvm_", "\"UP\"");
    }

    /** Health is open, so its probe with a slash more may answer: the same one word, and no component. */
    @Test
    void theHealthProbeWithASlash_saysNoMoreThanUp() throws Exception {
        mockMvc.perform(get(URI.create("/actuator/health/liveness/")))
                .andExpect(status().isOk()).andExpect(content().json("{\"status\":\"UP\"}", JsonCompareMode.STRICT));
    }
}
