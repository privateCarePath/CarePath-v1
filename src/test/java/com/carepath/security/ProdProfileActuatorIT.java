package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.endpoint.web.WebEndpointsSupplier;
import org.springframework.boot.actuate.endpoint.web.ExposableWebEndpoint;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Under the {@code prod} profile the actuator exposes health and nothing else:
 * not info, not the Prometheus scrape, and not the endpoints that are off in
 * every profile (env, heapdump, loggers, ...), even to an authenticated monitor.
 *
 * <p>{@code test} stays active first for the secrets and the test migrations;
 * {@code prod} comes last so its settings win. The overrides below are
 * deployment-only differences (Flyway is off by default in prod, Redis is TLS, the proxy has an address).
 */
@AutoConfigureMockMvc
@ActiveProfiles({"test", "prod"})
@TestPropertySource(properties = {"RUN_FLYWAY_ON_BOOT=true", "spring.data.redis.ssl.enabled=false",
        "server.tomcat.remoteip.internal-proxies=172\\.30\\.0\\.10"})
class ProdProfileActuatorIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private WebEndpointsSupplier endpoints;

    @Test
    void onlyHealthIsExposed() {
        List<String> ids = endpoints.getEndpoints().stream()
                .map(ExposableWebEndpoint::getEndpointId).map(Object::toString).toList();
        assertThat(ids).containsExactly("health");
    }

    @Test
    void healthIsReachableAndEverythingElseIsAbsent() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        for (String endpoint : List.of("info", "prometheus", "env", "heapdump", "loggers", "beans", "mappings")) {
            // Not exposed means not routed: the monitor's own credentials get nothing.
            int status = mockMvc.perform(get("/actuator/" + endpoint)
                            .with(httpBasic("carepath-monitor", "test-management-password")))
                    .andReturn().getResponse().getStatus();
            assertThat(status).as(endpoint).isIn(401, 403, 404);
        }
    }
}
