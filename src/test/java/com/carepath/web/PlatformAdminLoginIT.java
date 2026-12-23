package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.carepath.support.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** STF-R12: platform sign-in with lockout, uniform failures and an audit row for every outcome. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PlatformAdminLoginIT extends IntegrationTest {

    private static final String PASSWORD = "Operator-Pass-42";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private String email;
    private long adminId;

    @BeforeEach
    void operator() {
        email = "ops-" + UUID.randomUUID() + "@platform.test";
        adminId = jdbc.queryForObject("INSERT INTO platform_admin (email, password_hash) VALUES (?, ?) RETURNING id",
                Long.class, email, passwordEncoder.encode(PASSWORD));
    }

    @Test
    void aSuccessfulSignIn_isAudited_andItsTokenWorks() throws Exception {
        JsonNode body = objectMapper.readTree(login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expires_in").value(900))
                .andReturn().getResponse().getContentAsString());

        mockMvc.perform(get("/api/v1/platform/facilities").param("status", "REJECTED")
                        .header("Authorization", "Bearer " + body.get("token").asText()))
                .andExpect(status().isOk());
        assertThat(audits()).containsExactly(Map.of("action", "LOGIN_SUCCEEDED", "reason", "-"));
    }

    @Test
    void repeatedWrongPasswords_lockTheOperatorOut_evenAgainstTheRightPassword_andEveryAttemptIsAudited()
            throws Exception {
        for (int i = 0; i < 5; i++) {
            login(email, "wrong-password-" + i).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        List<Map<String, String>> rows = audits();
        assertThat(rows).hasSize(5).allSatisfy(r -> assertThat(r).containsEntry("action", "LOGIN_FAILED")
                .containsEntry("reason", "wrong password"));
        // The lock is checked before the account is looked up (legacy), so that row names no admin.
        long lastWrong = jdbc.queryForObject("SELECT max(id) FROM platform_admin_audit_log WHERE platform_admin_id = ?",
                Long.class, adminId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log WHERE id > ? "
                + "AND platform_admin_id IS NULL AND action = 'LOGIN_FAILED' AND reason = 'locked out'",
                Integer.class, lastWrong)).isPositive();
    }

    @Test
    void anInactiveOperator_withTheRightPassword_isTheUniform401() throws Exception {
        String inactive = "off-" + UUID.randomUUID() + "@platform.test";
        long id = jdbc.queryForObject("INSERT INTO platform_admin (email, password_hash, active) VALUES (?, ?, false) "
                + "RETURNING id", Long.class, inactive, passwordEncoder.encode(PASSWORD));

        String inactiveBody = body(login(inactive, PASSWORD).andExpect(status().isUnauthorized()));
        String wrongBody = body(login(email, "wrong-password").andExpect(status().isUnauthorized()));
        String unknownBody = body(login("nobody-" + UUID.randomUUID() + "@platform.test", PASSWORD)
                .andExpect(status().isUnauthorized()));

        assertThat(inactiveBody).isEqualTo(wrongBody).isEqualTo(unknownBody);
        assertThat(jdbc.queryForObject("SELECT reason FROM platform_admin_audit_log WHERE platform_admin_id = ?",
                String.class, id)).isEqualTo("inactive account");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log WHERE platform_admin_id IS NULL "
                + "AND reason = 'unknown account' AND created_at > now() - interval '1 minute'", Integer.class)).isPositive();
    }

    @Test
    void noEmailInLogsOrAudit(CapturedOutput output) throws Exception {
        login(email, "wrong-password").andExpect(status().isUnauthorized());
        login(email, PASSWORD).andExpect(status().isOk());

        assertThat(output.getAll()).doesNotContain(email);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log WHERE reason LIKE ?",
                Integer.class, "%" + email + "%")).isZero();
    }

    private List<Map<String, String>> audits() {
        return jdbc.queryForList("SELECT action, COALESCE(reason, '-') AS reason FROM platform_admin_audit_log "
                        + "WHERE platform_admin_id = ? ORDER BY id", adminId).stream()
                .map(r -> Map.of("action", (String) r.get("action"), "reason", (String) r.get("reason")))
                .toList();
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/platform/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String body(ResultActions actions) throws Exception {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(
                actions.andReturn().getResponse().getContentAsString());
        node.remove("timestamp");
        return node.toString();
    }
}
