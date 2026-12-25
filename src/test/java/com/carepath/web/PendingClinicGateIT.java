package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Disadvantage #4: a PENDING clinic's admin reaches the setup calls and nothing else.
 * {@link #everyOtherEndpoint_isRefused_whilePending()} walks every registered endpoint, so
 * a new one is refused for a PENDING clinic until someone adds it to the setup list.
 */
@AutoConfigureMockMvc
class PendingClinicGateIT extends IntegrationTest {

    /** Method + path of the setup calls, as {@code PendingClinicSetup} lists them. */
    private static final Set<String> SETUP = Set.of(
            "GET /api/v1/clinic/status",
            "GET /api/v1/clinic/staff",
            "GET /api/v1/clinic/staff/pending",
            "POST /api/v1/clinic/staff/{roleId}/cancel",
            "POST /api/v1/users/invite",
            "POST /api/v1/users/{id}/invite",
            "GET /api/v1/users/{id}",
            "GET /api/v1/me/profile",
            "POST /api/v1/me/email-code",
            "POST /api/v1/me/email-code/confirm",
            "GET /api/v1/me/licence",
            "PUT /api/v1/me/licence");

    /** Not tenant-bound, or public: the gate never applies to them. */
    private static final List<String> NOT_GATED = List.of(
            "/api/v1/auth/", "/api/v1/platform/", "/api/v1/portal/", "/api/v1/facilities/search", "/api/v1/health");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private StaffFixtures staff;
    private long clinic;
    private Member owner;

    @BeforeEach
    void pendingClinic() {
        staff = new StaffFixtures(jdbc);
        clinic = PlatformFixtures.completeFacility(jdbc, "PENDING");
        owner = staff.active(clinic, StaffType.ADMIN);
    }

    @Test
    void setupCalls_work_whilePending() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/status").with(owner.auth())).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/clinic/staff").with(owner.auth())).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/clinic/staff/pending").with(owner.auth())).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/" + owner.userId()).with(owner.auth())).andExpect(status().isOk());

        invite().andExpect(status().isCreated());
        JsonNode pending = json(mockMvc.perform(get("/api/v1/clinic/staff/pending").with(owner.auth())));
        assertThat(pending).hasSize(1);
        long userId = pending.get(0).get("user_id").asLong();
        long roleId = pending.get(0).get("staff_role_id").asLong();
        mockMvc.perform(post("/api/v1/users/" + userId + "/invite").with(owner.auth())).andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/clinic/staff/" + roleId + "/cancel").with(owner.auth()))
                .andExpect(status().isNoContent());
    }

    @Test
    void everyOtherEndpoint_isRefused_whilePending() throws Exception {
        List<String> checked = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/v1/") || NOT_GATED.stream().anyMatch(pattern::startsWith)) {
                    continue;
                }
                for (RequestMethod method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    if (SETUP.contains(method.name() + " " + pattern)) {
                        continue;
                    }
                    String path = pattern.replaceAll("\\{[^}]+}", "1");
                    ResultActions result = mockMvc.perform(request(HttpMethod.valueOf(method.name()), path)
                            .with(TestAuthentication.staff(owner.userId(), owner.personId(), clinic,
                                    StaffType.ADMIN, StaffType.DOCTOR))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"));
                    int code = result.andReturn().getResponse().getStatus();
                    String body = result.andReturn().getResponse().getContentAsString();
                    assertThat(code).as(method + " " + pattern).isEqualTo(403);
                    assertThat(body).as(method + " " + pattern).contains("FACILITY_NOT_VERIFIED");
                    checked.add(method + " " + pattern);
                }
            }
        }
        assertThat(checked).as("the sweep found the patient endpoints").anyMatch(e -> e.contains("/api/v1/patients"));
    }

    @Test
    void pendingAdminWhoIsAlsoADoctor_cannotReachPatients() throws Exception {
        RequestPostProcessor ownerDoctor = TestAuthentication.staff(owner.userId(), owner.personId(), clinic,
                StaffType.ADMIN, StaffType.DOCTOR);
        refused(mockMvc.perform(post("/api/v1/patients").with(ownerDoctor).contentType(MediaType.APPLICATION_JSON)
                .content("{}")));
        refused(mockMvc.perform(get("/api/v1/patients/search").param("file_no", "1").with(ownerDoctor)));
    }

    @Test
    void pathVariants_areNotSetup() throws Exception {
        refused(mockMvc.perform(get("/api/v1/clinic/staff/").with(owner.auth())));
        refused(mockMvc.perform(request(HttpMethod.DELETE, "/api/v1/clinic/staff/pending").with(owner.auth())));
        refused(mockMvc.perform(get("/api/v1/clinic/staff/pending/x").with(owner.auth())));
        refused(mockMvc.perform(post("/api/v1/users/abc/invite").with(owner.auth())));
        refused(mockMvc.perform(post("/api/v1/clinic/staff/1/revoke").with(owner.auth())));
    }

    @Test
    void setupCalls_needTheAdminRole() throws Exception {
        RequestPostProcessor nurse = TestAuthentication.staff(owner.userId(), owner.personId(), clinic, StaffType.NURSE);
        refused(mockMvc.perform(get("/api/v1/clinic/status").with(nurse)));
        refused(mockMvc.perform(get("/api/v1/users/" + owner.userId()).with(nurse)));
    }

    @Test
    void clinicStatus_saysPendingThenVerified() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/status").with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("PENDING"))
                .andExpect(jsonPath("$.created_at").isNotEmpty());

        moveTo("VERIFIED");
        mockMvc.perform(get("/api/v1/clinic/status").with(owner.auth()))
                .andExpect(jsonPath("$.verification_status").value("VERIFIED"));
    }

    @Test
    void rejectedWhileSignedIn_setupCallsAre403() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/staff").with(owner.auth())).andExpect(status().isOk());
        jdbc.update("UPDATE facility SET verification_status = 'REJECTED', rejection_reason = 'not real' WHERE id = ?",
                clinic);
        refused(mockMvc.perform(get("/api/v1/clinic/staff").with(owner.auth())));
    }

    @Test
    void verification_opensEverything_onTheNextRequest() throws Exception {
        jdbc.update("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, status, specialty) "
                + "VALUES (?, ?, ?, 'DOCTOR', 'ACTIVE', 'General Practice')", owner.personId(), clinic, owner.userId());
        RequestPostProcessor ownerDoctor = TestAuthentication.staff(owner.userId(), owner.personId(), clinic,
                StaffType.ADMIN, StaffType.DOCTOR);
        refused(mockMvc.perform(get("/api/v1/patients/search").param("file_no", "1").with(ownerDoctor)));

        moveTo("VERIFIED");
        mockMvc.perform(get("/api/v1/patients/search").param("file_no", "1").with(ownerDoctor))
                .andExpect(status().isOk());
    }

    private void moveTo(String status) {
        jdbc.update("UPDATE facility SET verification_status = ? WHERE id = ?", status, clinic);
    }

    private ResultActions invite() throws Exception {
        return mockMvc.perform(post("/api/v1/users/invite").with(owner.auth()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("full_name", "New Doctor",
                        "email", "doc-" + UUID.randomUUID() + "@example.test", "staff_types", List.of("DOCTOR"),
                        "specialty", "General Practice"))));
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private static void refused(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }
}
