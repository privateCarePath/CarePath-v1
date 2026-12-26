package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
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

import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The platform's review page: one clinic, its first admin and its decisions; re-sending the admin's invite. */
@AutoConfigureMockMvc
class PlatformFacilityDetailIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;

    private long adminId;

    @BeforeEach
    void seededAdmin() {
        adminId = PlatformFixtures.seededAdminId(jdbc);
    }

    @Test
    void detail_returnsFacilityFirstAdminAndHistory() throws Exception {
        String email = "owner-" + UUID.randomUUID() + "@example.test";
        String licence = "MOH-MN-2024-" + UUID.randomUUID().toString().substring(0, 8);
        long facilityId = json(onboard(email, licence)).get("facility_id").asLong();
        verify(facilityId);

        JsonNode detail = json(mockMvc.perform(get("/api/v1/platform/facilities/{id}", facilityId)
                .with(platformAdmin(adminId))).andExpect(status().isOk()));

        assertThat(detail.at("/facility/verification_status").asString()).isEqualTo("VERIFIED");
        assertThat(detail.at("/facility/license_number").asString()).isEqualTo(licence);
        assertThat(detail.at("/first_admin/email").asString()).isEqualTo(email);
        assertThat(detail.at("/first_admin/full_name").asString()).isEqualTo("Dr. Hossam");
        assertThat(detail.at("/first_admin/status").asString()).isEqualTo("INVITED");
        assertThat(detail.at("/first_admin/invite_expires_at").asString()).isNotBlank();
        List<String> actions = new ArrayList<>();
        detail.get("history").forEach(entry -> {
            actions.add(entry.get("action").asString());
            assertThat(entry.has("platform_admin_id")).isFalse();
            assertThat(entry.has("email")).isFalse();
            assertThat(entry.get("at").asString()).isNotBlank();
        });
        assertThat(actions).containsExactly("VERIFY", "ONBOARD");
    }

    @Test
    void detail_unknownFacility_is404() throws Exception {
        mockMvc.perform(get("/api/v1/platform/facilities/{id}", 987654321L).with(platformAdmin(adminId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_FOUND"));
    }

    @Test
    void reinvite_issuesNewLink_oldOneStopsWorking_andIsAudited() throws Exception {
        JsonNode onboarded = json(onboard("owner-" + UUID.randomUUID() + "@example.test"));
        long facilityId = onboarded.get("facility_id").asLong();
        verify(facilityId);

        JsonNode reinvite = json(mockMvc.perform(post("/api/v1/platform/facilities/{id}/first-admin/invite", facilityId)
                        .with(platformAdmin(adminId)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store"))));
        assertThat(reinvite.get("invite_url").asString()).contains("/invite#token=");

        accept(onboarded.get("invite_url").asString()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVITE_INVALID"));
        accept(reinvite.get("invite_url").asString()).andExpect(status().isOk());

        assertThat(jdbc.queryForList("SELECT action FROM platform_admin_audit_log WHERE facility_id = ? "
                + "ORDER BY id", String.class, facilityId)).containsExactly("ONBOARD", "VERIFY", "REINVITE");
    }

    @Test
    void reinvite_afterAdminJoined_is409() throws Exception {
        JsonNode onboarded = json(onboard("owner-" + UUID.randomUUID() + "@example.test"));
        long facilityId = onboarded.get("facility_id").asLong();
        verify(facilityId);
        accept(onboarded.get("invite_url").asString()).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/platform/facilities/{id}/first-admin/invite", facilityId).with(platformAdmin(adminId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_ACTIVE"));
    }

    @Test
    void reinvite_facilityWithoutAdmin_is404() throws Exception {
        long bare = PlatformFixtures.facility(jdbc, "VERIFIED");
        mockMvc.perform(post("/api/v1/platform/facilities/{id}/first-admin/invite", bare).with(platformAdmin(adminId)))
                .andExpect(status().isNotFound());
    }

    private ResultActions onboard(String email) throws Exception {
        return onboard(email, "MOH-T-" + UUID.randomUUID());
    }

    /** Each clinic needs its own licence: two live clinics cannot share one (V8). */
    private ResultActions onboard(String email, String licence) throws Exception {
        Map<String, Object> request = Map.of("type", "CLINIC", "name", "Nour El Hayah Family Clinic",
                "license_number", licence, "phone", "0862345561",
                "first_admin", Map.of("full_name", "Dr. Hossam", "email", email));
        return mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());
    }

    private void verify(long facilityId) throws Exception {
        mockMvc.perform(post("/api/v1/platform/facilities/{id}/verify", facilityId).with(platformAdmin(adminId))
                        .contentType(MediaType.APPLICATION_JSON).content(PlatformFixtures.ALL_CHECKS))
                .andExpect(status().isOk());
    }

    private ResultActions accept(String inviteUrl) throws Exception {
        String token = inviteUrl.substring(inviteUrl.indexOf("#token=") + "#token=".length());
        return mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("token", token, "password", "Owner-Pass-123"))));
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
