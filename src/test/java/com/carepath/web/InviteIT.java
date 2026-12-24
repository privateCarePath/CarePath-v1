package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.security.Tokens;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** STF-R1, AUTH-R12…R15 and D14: 72-hour invites, delivered by hand, accepted once. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InviteIT extends IntegrationTest {

    private static final String PASSWORD = "New-Staff-Pass-1";
    private static final String URL_PATTERN = "^https://app\\.carepath\\.test/invite#token=[A-Za-z0-9_-]{43}$";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;

    private StaffFixtures staff;
    private long clinic;
    private Member admin;

    @BeforeEach
    void clinic() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
    }

    @Test
    void invite_thenAccept_activatesUserAndGrant_andTokenCannotBeReused() throws Exception {
        JsonNode invite = json(invite("NURSE", null).andExpect(status().isCreated()));
        long userId = invite.get("user_id").asLong();
        long grantId = invite.get("staff_role_id").asLong();
        assertThat(jdbc.queryForObject("SELECT status FROM staff_role WHERE id = ?", String.class, grantId))
                .isEqualTo("PENDING");

        JsonNode accepted = json(accept(token(invite)).andExpect(status().isOk()));

        assertThat(accepted.get("token").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean.class, userId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM staff_role WHERE id = ?", String.class, grantId))
                .isEqualTo("ACTIVE");
        mockMvc.perform(get("/api/v1/users/{id}", userId).header("Authorization", "Bearer " + accepted.get("token").asText()))
                .andExpect(status().isOk());

        accept(token(invite)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
    }

    @Test
    void acceptingAnInvite_datesThePassword() throws Exception {
        JsonNode invite = json(invite("NURSE", null).andExpect(status().isCreated()));
        accept(token(invite)).andExpect(status().isOk());

        Map<String, Object> login = jdbc.queryForMap("SELECT credential_version, password_changed_at, password_link_by "
                + "FROM app_user WHERE id = ?", invite.get("user_id").asLong());
        assertThat(login).containsEntry("credential_version", 1).containsEntry("password_link_by", null);
        assertThat(login.get("password_changed_at")).isNotNull();
    }

    @Test
    void concurrentAccept_activatesOnce() throws Exception {
        String token = token(json(invite("NURSE", null)));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return accept(token).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> call : calls) {
                statuses.add(call.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token r JOIN invite_token i ON i.user_id = r.user_id "
                + "WHERE i.token_hash = ?", Integer.class, Tokens.sha256Hex(token))).isEqualTo(1);
    }

    @Test
    void expiredInvite_isRejected() throws Exception {
        String token = token(json(invite("NURSE", null)));
        jdbc.update("UPDATE invite_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                Tokens.sha256Hex(token));

        accept(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVITE_INVALID"));
    }

    @Test
    void supersededInvite_isRejected_sameErrorAsUnknown() throws Exception {
        JsonNode first = json(invite("NURSE", null));
        String reissued = token(json(mockMvc.perform(post("/api/v1/users/{id}/invite", first.get("user_id").asLong())
                .with(admin.auth())).andExpect(status().isCreated())));

        String unknown = accept("no-such-token-" + UUID.randomUUID()).andReturn().getResponse().getContentAsString();
        String superseded = accept(token(first)).andExpect(status().isBadRequest()).andReturn().getResponse()
                .getContentAsString();
        assertThat(withoutTimestamp(superseded)).isEqualTo(withoutTimestamp(unknown));

        accept(reissued).andExpect(status().isOk());
    }

    @Test
    void reinvite_ofAnActiveUser_is409() throws Exception {
        mockMvc.perform(post("/api/v1/users/{id}/invite", admin.userId()).with(admin.auth()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_ACTIVE"));
    }

    @Test
    void acceptForUnverifiedFacility_is403_andTokenStillUsable() throws Exception {
        String token = token(json(invite("NURSE", null)));
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", clinic);

        accept(token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));

        jdbc.update("UPDATE facility SET verification_status = 'VERIFIED' WHERE id = ?", clinic);
        accept(token).andExpect(status().isOk());
    }

    @Test
    void inviteUrl_isFragmentOnly_andNeverLogged(CapturedOutput output) throws Exception {
        JsonNode invite = json(invite("RECEPTIONIST", null));
        String url = invite.get("invite_url").asText();

        assertThat(url).matches(URL_PATTERN);
        assertThat(output.getAll()).doesNotContain(token(invite));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invite_token WHERE token_hash = ?", Integer.class,
                token(invite))).isZero();
    }

    @Test
    void inviteResponse_isNoStore() throws Exception {
        invite("NURSE", null)
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.expires_at").isNotEmpty());
    }

    @Test
    void cancelPendingInvite() throws Exception {
        JsonNode invite = json(invite("NURSE", null));
        long grantId = invite.get("staff_role_id").asLong();

        mockMvc.perform(post("/api/v1/clinic/staff/{id}/cancel", grantId).with(admin.auth()))
                .andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT status FROM staff_role WHERE id = ?", String.class, grantId))
                .isEqualTo("REJECTED");
        accept(token(invite)).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/clinic/staff/{id}/cancel", grantId).with(admin.auth()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_PENDING"));
        mockMvc.perform(post("/api/v1/clinic/staff/{id}/cancel", admin.grantId()).with(admin.auth()))
                .andExpect(status().isConflict());
    }

    @Test
    void cancel_ofAnotherFacilitysInvite_is404() throws Exception {
        Member otherAdmin = staff.active(staff.verifiedClinic(), StaffType.ADMIN);
        long grantId = json(invite("NURSE", null)).get("staff_role_id").asLong();

        mockMvc.perform(post("/api/v1/clinic/staff/{id}/cancel", grantId).with(otherAdmin.auth()))
                .andExpect(status().isNotFound());
    }

    @Test
    void doctorCallingInvite_is403() throws Exception {
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        mockMvc.perform(post("/api/v1/users/invite").with(doctor.auth()).contentType(MediaType.APPLICATION_JSON)
                        .content(body("x-" + UUID.randomUUID() + "@example.test", "NURSE", null)))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateEmail_is409() throws Exception {
        String email = "dup-" + UUID.randomUUID() + "@example.test";
        inviteWith(email, "NURSE", null).andExpect(status().isCreated());

        inviteWith(email.toUpperCase(), "NURSE", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void doctorInvite_needsASpecialty() throws Exception {
        invite("DOCTOR", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCTOR_SPECIALTY_REQUIRED"));
        invite("DOCTOR", "Cardiology").andExpect(status().isCreated());
    }

    @Test
    void acceptWithAShortPassword_is400() throws Exception {
        String token = token(json(invite("NURSE", null)));
        mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", token, "password", "short"))))
                .andExpect(status().isBadRequest());
        accept(token).andExpect(status().isOk());
    }

    @Test
    void invite_withTwoRoles_createsTwoPendingGrants_bothActivateOnAccept() throws Exception {
        JsonNode invite = json(invite("ADMIN,DOCTOR", "Cardiology").andExpect(status().isCreated()));
        long userId = invite.get("user_id").asLong();
        List<Map<String, Object>> grants = jdbc.queryForList("SELECT staff_type, status, specialty FROM staff_role "
                + "WHERE app_user_id = ? ORDER BY staff_type", userId);
        assertThat(grants).extracting(g -> g.get("staff_type")).containsExactly("ADMIN", "DOCTOR");
        assertThat(grants).extracting(g -> g.get("status")).containsOnly("PENDING");
        assertThat(grants.get(0).get("specialty")).isNull();
        assertThat(grants.get(1).get("specialty")).isEqualTo("Cardiology");

        accept(token(invite)).andExpect(status().isOk());

        assertThat(jdbc.queryForList("SELECT status FROM staff_role WHERE app_user_id = ?", String.class, userId))
                .containsOnly("ACTIVE").hasSize(2);
    }

    @Test
    void invite_duplicateRoles_is400() throws Exception {
        invite("NURSE,NURSE", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.staff_types").exists());
    }

    @Test
    void invite_noRoles_is400() throws Exception {
        invite("", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.staff_types").exists());
    }

    @Test
    void invite_doctorAmongRoles_needsSpecialty() throws Exception {
        invite("ADMIN,DOCTOR", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCTOR_SPECIALTY_REQUIRED"));
    }

    @Test
    void pending_carriesUserIdAndExpiry() throws Exception {
        JsonNode invite = json(invite("RECEPTIONIST", null).andExpect(status().isCreated()));
        long userId = invite.get("user_id").asLong();

        JsonNode pending = json(mockMvc.perform(get("/api/v1/clinic/staff/pending").with(admin.auth()))
                .andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode entry : pending) {
            if (entry.get("user_id").asLong() == userId) {
                mine = entry;
            }
        }
        assertThat(mine).isNotNull();
        java.time.OffsetDateTime expires = java.time.OffsetDateTime.parse(mine.get("invite_expires_at").asText());
        assertThat(expires).isBetween(java.time.OffsetDateTime.now().plusHours(71), java.time.OffsetDateTime.now().plusHours(73));
    }

    @Test
    void roster_carriesUserId() throws Exception {
        JsonNode roster = json(mockMvc.perform(get("/api/v1/clinic/staff").with(admin.auth())).andExpect(status().isOk()));
        assertThat(roster.get(0).get("user_id").asLong()).isEqualTo(admin.userId());
    }

    /** STP-12: an invite cancelled before anyone used it leaves nothing behind that needs the old name. */
    @Test
    void aCancelledInvite_canBeSentAgain_withTheSameEmail() throws Exception {
        String email = "again-" + UUID.randomUUID() + "@example.test";
        JsonNode first = json(inviteWith(email, "NURSE", null).andExpect(status().isCreated()));
        mockMvc.perform(post("/api/v1/clinic/staff/{id}/cancel", first.get("staff_role_id").asLong()).with(admin.auth()))
                .andExpect(status().isNoContent());

        JsonNode second = json(mockMvc.perform(post("/api/v1/users/invite").with(admin.auth())
                .contentType(MediaType.APPLICATION_JSON).content(body(email.toUpperCase(), "DOCTOR", "Cardiology")
                        .replace("New Staff", "Hana Adel"))).andExpect(status().isCreated()));

        accept(token(first)).andExpect(status().isBadRequest());
        JsonNode joined = json(accept(token(second)).andExpect(status().isOk()));
        assertThat(joined.at("/user/full_name").asText()).isEqualTo("Hana Adel");
        assertThat(joined.at("/user/specialty").asText()).isEqualTo("Cardiology");
        JsonNode row = null;
        for (JsonNode entry : json(mockMvc.perform(get("/api/v1/clinic/staff").with(admin.auth())))) {
            if (entry.get("user_id").asLong() == joined.at("/user/id").asLong()) {
                assertThat(row).as("one role only").isNull();
                row = entry;
            }
        }
        assertThat(row).isNotNull();
        assertThat(row.get("full_name").asText()).isEqualTo("Hana Adel");
        assertThat(row.get("staff_type").asText()).isEqualTo("DOCTOR");
    }

    /** STP-11, Review Focus 3: past visits show the login's name, so a login never gets another one. */
    @Test
    void aFormerMembersEmail_isRefused_andNothingIsRenamed() throws Exception {
        Member former = staff.member(clinic, StaffType.RECEPTIONIST, "REJECTED", true);
        String email = staff.email(former);
        for (String typed : List.of(email, email.toUpperCase())) {
            String answer = inviteWith(typed, "NURSE", null).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FORMER_STAFF_EMAIL"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(answer).doesNotContain("Staff Person").doesNotContainIgnoringCase(email);
        }
        assertThat(jdbc.queryForMap("SELECT u.full_name AS login, p.full_name AS person FROM app_user u "
                + "JOIN person p ON p.id = u.person_id WHERE u.id = ?", former.userId()))
                .containsEntry("login", "Staff Person").containsEntry("person", "Staff Person");
    }

    @Test
    void anActiveMembersEmail_isTaken() throws Exception {
        inviteWith(staff.email(admin), "NURSE", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    private ResultActions invite(String type, String specialty) throws Exception {
        return inviteWith("staff-" + UUID.randomUUID() + "@example.test", type, specialty);
    }

    private ResultActions inviteWith(String email, String type, String specialty) throws Exception {
        return mockMvc.perform(post("/api/v1/users/invite").with(admin.auth()).contentType(MediaType.APPLICATION_JSON)
                .content(body(email, type, specialty)));
    }

    private String body(String email, String type, String specialty) throws Exception {
        // Several roles are written comma-separated: "ADMIN,DOCTOR".
        Map<String, Object> body = new java.util.HashMap<>(Map.of("full_name", "New Staff", "email", email,
                "staff_types", type.isEmpty() ? List.of() : List.of(type.split(","))));
        if (specialty != null) {
            body.put("specialty", specialty);
        }
        return objectMapper.writeValueAsString(body);
    }

    private ResultActions accept(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("token", token, "password", PASSWORD))));
    }

    static String token(JsonNode invite) {
        String url = invite.get("invite_url").asText();
        return url.substring(url.indexOf("#token=") + "#token=".length());
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private JsonNode withoutTimestamp(String body) throws Exception {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(body);
        node.remove("timestamp");
        return node;
    }
}
