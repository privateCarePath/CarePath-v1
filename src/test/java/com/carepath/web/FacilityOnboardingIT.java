package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.carepath.domain.StaffRole;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * D10: {@code POST /api/v1/platform/facilities} creates the facility (PENDING), the
 * first admin's person, an inactive app_user with no password and a PENDING ADMIN
 * grant in one transaction, and writes one ONBOARD audit row.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class FacilityOnboardingIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @MockitoSpyBean
    private StaffRoleRepository staffRoles;

    private long adminId;

    @BeforeEach
    void seededAdmin() {
        adminId = PlatformFixtures.seededAdminId(jdbc);
    }

    @AfterEach
    void resetSpy() {
        reset(staffRoles);
    }

    @Test
    void onboard_createsAllFourRowsAtomically() throws Exception {
        String email = uniqueEmail();
        JsonNode body = json(onboard("Nile Clinic", email.toUpperCase())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.verification_status").value("PENDING")));
        long facilityId = body.get("facility_id").asLong();

        assertThat(jdbc.queryForObject("SELECT verification_status FROM facility WHERE id = ?", String.class, facilityId))
                .isEqualTo("PENDING");
        Map<String, Object> user = jdbc.queryForMap(
                "SELECT id, person_id, email, active, password_hash FROM app_user WHERE facility_id = ?", facilityId);
        assertThat(user.get("email")).isEqualTo(email); // lower-cased (R6)
        assertThat(user.get("active")).isEqualTo(false);
        assertThat(user.get("password_hash")).isNull();
        long personId = ((Number) user.get("person_id")).longValue();
        assertThat(jdbc.queryForObject("SELECT national_id_hash FROM person WHERE id = ?", String.class, personId))
                .isNull();
        Map<String, Object> grant = jdbc.queryForMap(
                "SELECT person_id, app_user_id, staff_type, status FROM staff_role WHERE clinic_id = ?", facilityId);
        assertThat(grant).containsEntry("staff_type", "ADMIN").containsEntry("status", "PENDING");
        assertThat(((Number) grant.get("person_id")).longValue()).isEqualTo(personId);
        assertThat(((Number) grant.get("app_user_id")).longValue()).isEqualTo(((Number) user.get("id")).longValue());
    }

    /** D13: the same email onboarded twice is two facilities and two persons, never a match. */
    @Test
    void onboard_sameEmailTwice_isTwoPersons() throws Exception {
        String email = uniqueEmail();
        long first = json(onboard("First", email).andExpect(status().isCreated())).get("facility_id").asLong();
        long second = json(onboard("Second", email).andExpect(status().isCreated())).get("facility_id").asLong();

        assertThat(first).isNotEqualTo(second);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT person_id) FROM app_user WHERE email = ?",
                Integer.class, email)).isEqualTo(2);
    }

    /** D14: the platform admin receives the first admin's invite link once, in the 201. */
    @Test
    void onboard_returnsInviteUrlOnce() throws Exception {
        JsonNode body = json(onboard("Invited", uniqueEmail())
                .andExpect(status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", org.hamcrest.Matchers.containsString("no-store"))));
        long facilityId = body.get("facility_id").asLong();

        assertThat(body.get("invite_url").asText()).matches("^https://app\\.carepath\\.test/invite#token=[A-Za-z0-9_-]{43}$");
        assertThat(body.get("expires_at").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invite_token WHERE facility_id = ? AND used_at IS NULL",
                Integer.class, facilityId)).isEqualTo(1);
    }

    @Test
    void onboard_failureLeavesNothing() throws Exception {
        String name = "Doomed " + UUID.randomUUID();
        String email = uniqueEmail();
        doThrow(new IllegalStateException("forced")).when(staffRoles).save(any(StaffRole.class));

        onboard(name, email).andExpect(status().isInternalServerError());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM facility WHERE name = ?", Integer.class, name)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM person WHERE email = ?", Integer.class, email)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE email = ?", Integer.class, email)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log a WHERE action = 'ONBOARD' "
                + "AND NOT EXISTS (SELECT 1 FROM facility f WHERE f.id = a.facility_id)", Integer.class)).isZero();
    }

    @Test
    void onboard_isAudited() throws Exception {
        long facilityId = json(onboard("Audited", uniqueEmail()).andExpect(status().isCreated()))
                .get("facility_id").asLong();

        assertThat(jdbc.queryForList("SELECT platform_admin_id FROM platform_admin_audit_log "
                + "WHERE facility_id = ? AND action = 'ONBOARD'", Long.class, facilityId)).containsExactly(adminId);
    }

    @Test
    void onboard_responseCarriesNoEmail(CapturedOutput output) throws Exception {
        String email = uniqueEmail();
        String response = onboard("Quiet", email).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain(email).doesNotContain("Founder");
        assertThat(output.getAll()).doesNotContain(email);
    }

    @Test
    void onboard_validatesTheRequest() throws Exception {
        mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"CLINIC\",\"name\":\"No admin\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"LAB\",\"name\":\"Lab\",\"first_admin\":"
                                + "{\"full_name\":\"A\",\"email\":\"a@b.test\"}}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"CLINIC\",\"name\":\"Bad email\",\"first_admin\":"
                                + "{\"full_name\":\"A\",\"email\":\"not-an-email\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void onboard_storesLicenceAndPhone() throws Exception {
        long facilityId = json(onboard(request("Licensed", uniqueEmail(),
                Map.of("license_number", "MOH-MN-2024-04417", "phone", "0862345561"), Map.of()))
                .andExpect(status().isCreated())).get("facility_id").asLong();

        Map<String, Object> row = jdbc.queryForMap("SELECT license_number, phone FROM facility WHERE id = ?", facilityId);
        assertThat(row).containsEntry("license_number", "MOH-MN-2024-04417").containsEntry("phone", "0862345561");
    }

    @Test
    void onboard_ownerWhoIsAlsoADoctor_getsTwoPendingGrants() throws Exception {
        JsonNode body = json(onboard(request("Owner doctor", uniqueEmail(), Map.of(),
                Map.of("also_doctor", true, "specialty", "Pediatrics"))).andExpect(status().isCreated()));
        long facilityId = body.get("facility_id").asLong();

        List<Map<String, Object>> grants = jdbc.queryForList("SELECT staff_type, status, app_user_id, specialty "
                + "FROM staff_role WHERE clinic_id = ? ORDER BY staff_type", facilityId);
        assertThat(grants).extracting(g -> g.get("staff_type")).containsExactly("ADMIN", "DOCTOR");
        assertThat(grants).extracting(g -> g.get("status")).containsOnly("PENDING");
        assertThat(grants.get(0).get("app_user_id")).isNotNull().isEqualTo(grants.get(1).get("app_user_id"));
        assertThat(grants.get(1).get("specialty")).isEqualTo("Pediatrics");

        verify(facilityId);
        accept(body.get("invite_url").asText()).andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT status FROM staff_role WHERE clinic_id = ?", String.class, facilityId))
                .containsOnly("ACTIVE").hasSize(2);
    }

    @Test
    void onboard_alsoDoctorWithoutSpecialty_is400() throws Exception {
        onboard(request("No specialty", uniqueEmail(), Map.of(), Map.of("also_doctor", true)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCTOR_SPECIALTY_REQUIRED"));
    }

    @Test
    void onboard_badPhone_is400() throws Exception {
        onboard(request("Bad phone", uniqueEmail(), Map.of("phone", "12345"), Map.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.phone").exists());
    }

    @Test
    void list_showsFirstAdminStatus() throws Exception {
        JsonNode body = json(onboard("Status", uniqueEmail()).andExpect(status().isCreated()));
        long facilityId = body.get("facility_id").asLong();
        long bare = PlatformFixtures.facility(jdbc, "VERIFIED");

        assertThat(firstAdminStatus(facilityId)).isEqualTo("INVITED");
        assertThat(firstAdminStatus(bare)).isEqualTo("NONE");

        jdbc.update("UPDATE invite_token SET expires_at = now() - interval '1 hour' WHERE facility_id = ?", facilityId);
        assertThat(firstAdminStatus(facilityId)).isEqualTo("INVITE_EXPIRED");

        jdbc.update("UPDATE invite_token SET expires_at = now() + interval '1 hour' WHERE facility_id = ?", facilityId);
        verify(facilityId);
        accept(body.get("invite_url").asText()).andExpect(status().isOk());
        assertThat(firstAdminStatus(facilityId)).isEqualTo("JOINED");
    }

    private String firstAdminStatus(long facilityId) throws Exception {
        JsonNode list = json(mockMvc.perform(get("/api/v1/platform/facilities").with(platformAdmin(adminId)))
                .andExpect(status().isOk()));
        for (JsonNode facility : list) {
            if (facility.get("id").asLong() == facilityId) {
                return facility.get("first_admin_status").asText();
            }
        }
        throw new AssertionError("facility " + facilityId + " not listed");
    }

    private void verify(long facilityId) throws Exception {
        mockMvc.perform(post("/api/v1/platform/facilities/{id}/verify", facilityId).with(platformAdmin(adminId)))
                .andExpect(status().isOk());
    }

    private ResultActions accept(String inviteUrl) throws Exception {
        String token = inviteUrl.substring(inviteUrl.indexOf("#token=") + "#token=".length());
        return mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("token", token, "password", "Owner-Pass-123"))));
    }

    private Map<String, Object> request(String name, String email, Map<String, Object> extra,
                                        Map<String, Object> adminExtra) {
        Map<String, Object> admin = new HashMap<>(Map.of("full_name", "Founder of " + name, "email", email));
        admin.putAll(adminExtra);
        Map<String, Object> request = new HashMap<>(Map.of("type", "CLINIC", "name", name, "address", "1 Corniche",
                "timezone", "Africa/Cairo", "first_admin", admin));
        request.putAll(extra);
        return request;
    }

    private ResultActions onboard(Map<String, Object> request) throws Exception {
        return mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private ResultActions onboard(String name, String email) throws Exception {
        Map<String, Object> request = Map.of(
                "type", "CLINIC",
                "name", name,
                "address", "1 Corniche",
                "timezone", "Africa/Cairo",
                "first_admin", Map.of("full_name", "Founder of " + name, "email", email));
        return mockMvc.perform(post("/api/v1/platform/facilities").with(platformAdmin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private static String uniqueEmail() {
        return "founder-" + UUID.randomUUID() + "@example.test";
    }
}
