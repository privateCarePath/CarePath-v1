package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import com.carepath.support.AppRoleIntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Review #7 finding B1: the operator signs in, refreshes and signs out as the deployed database role. */
@AutoConfigureMockMvc
class PlatformSessionAsAppRoleIT extends AppRoleIntegrationTest {

    private static final String PASSWORD = "Operator-Pass-42";
    private static final String COOKIE = "carepath_platform_refresh";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void theApplicationRunsAsTheAppRole() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("carepath_app_it");
    }

    @Test
    void theOperatorSignsIn_refreshes_andSignsOut() throws Exception {
        String email = "ops-" + UUID.randomUUID() + "@platform.test";
        jdbc.update("INSERT INTO platform_admin (email, password_hash) VALUES (?, ?)", email, passwordEncoder.encode(PASSWORD));

        MvcResult login = mockMvc.perform(post("/api/v1/platform/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        Cookie first = login.getResponse().getCookie(COOKIE);
        assertThat(first).isNotNull();

        MvcResult refreshed = mockMvc.perform(post("/api/v1/platform/auth/refresh").cookie(first))
                .andExpect(status().isOk()).andReturn();
        Cookie second = refreshed.getResponse().getCookie(COOKIE);
        assertThat(second).isNotNull();

        mockMvc.perform(post("/api/v1/platform/auth/logout").cookie(second)).andExpect(status().is2xxSuccessful());
        mockMvc.perform(post("/api/v1/platform/auth/refresh").cookie(second)).andExpect(status().isUnauthorized());
    }
}
