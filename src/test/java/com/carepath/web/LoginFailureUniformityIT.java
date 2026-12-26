package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/** AUTH-R9: unknown email, wrong password and inactive credential answer identically. Staff realm; platform in Task 7. */
@AutoConfigureMockMvc
class LoginFailureUniformityIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void staffLogin_unknownEmail_wrongPassword_andInactiveAccount_answerIdentically() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member active = staff.active(clinic, StaffType.NURSE);
        staff.password(active, "Correct-Horse-9", passwordEncoder);
        Member invited = staff.pending(clinic, StaffType.NURSE); // inactive, no password yet

        List<MockHttpServletResponse> responses = new ArrayList<>();
        responses.add(login("nobody-" + System.nanoTime() + "@example.test", "Whatever-123", clinic));
        responses.add(login(staff.email(active), "Wrong-Password-1", clinic));
        responses.add(login(staff.email(invited), "Whatever-123", clinic));

        assertIdentical(responses);
    }

    /** POR-6. An account not set up yet has no email, unless one was typed into the database by hand. */
    @Test
    void portalLogin_unknownEmail_wrongPassword_andUnfinishedSetup_lookTheSame() throws Exception {
        String active = PortalFixtures.email();
        String pending = PortalFixtures.email();
        jdbc.update("INSERT INTO patient_account (person_id, status, email, password_hash, activated_at) "
                + "VALUES (?, 'ACTIVE', ?, ?, now())", person(), active, passwordEncoder.encode("Correct-Horse-9"));
        jdbc.update("INSERT INTO patient_account (person_id, email) VALUES (?, ?)", person(), pending);

        List<MockHttpServletResponse> responses = new ArrayList<>();
        for (String email : List.of(PortalFixtures.email(), active, pending)) {
            responses.add(mockMvc.perform(post("/api/v1/portal/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Wrong-Password-1"))))
                    .andReturn().getResponse());
        }
        assertIdentical(responses);
        assertThat(responses.get(0).getContentAsString()).contains("INVALID_CREDENTIALS");
    }

    private long person() {
        return jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
    }

    private MockHttpServletResponse login(String email, String password, long facilityId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", password, "facility_id", facilityId))))
                .andReturn().getResponse();
    }

    private void assertIdentical(List<MockHttpServletResponse> responses) throws Exception {
        MockHttpServletResponse first = responses.get(0);
        JsonNode firstBody = withoutTimestamp(first);
        for (MockHttpServletResponse response : responses) {
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(withoutTimestamp(response)).isEqualTo(firstBody);
            assertThat(response.getHeaderNames()).containsExactlyInAnyOrderElementsOf(first.getHeaderNames());
        }
    }

    private JsonNode withoutTimestamp(MockHttpServletResponse response) throws Exception {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(response.getContentAsString());
        node.remove("timestamp");
        return node;
    }
}
