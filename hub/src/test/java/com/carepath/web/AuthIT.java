package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.security.ParsedToken;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Staff login and refresh (AUTH-R7, R9…R11, R19…R21), legacy AuthIT's login cases plus A2's. */
@AutoConfigureMockMvc
class AuthIT extends IntegrationTest {

    static final String PASSWORD = "Correct-Horse-9";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JwtService jwtService;

    private StaffFixtures staff;

    @BeforeEach
    void fixtures() {
        staff = new StaffFixtures(jdbc);
    }

    private Member member(long clinic, StaffType type) {
        Member member = staff.active(clinic, type);
        staff.password(member, PASSWORD, passwordEncoder);
        return member;
    }

    @Test
    void login_succeeds_forCorrectCredentialsInAVerifiedFacility() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);

        JsonNode body = json(login(staff.email(admin), PASSWORD, admin.facilityId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expires_in").value(900))
                .andExpect(jsonPath("$.user.id").value(admin.userId())));

        ParsedToken parsed = jwtService.parse(body.get("token").asText());
        assertThat(parsed).isInstanceOf(ParsedToken.Staff.class);
        assertThat(((ParsedToken.Staff) parsed).user().staffTypes()).containsExactly(StaffType.ADMIN);
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", "Bearer " + body.get("token").asText()))
                .andExpect(status().isOk());
    }

    @Test
    void loginEmail_isCaseInsensitive() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);

        login(staff.email(admin).toUpperCase(), PASSWORD, admin.facilityId()).andExpect(status().isOk());
    }

    @Test
    void login_withWrongPassword_is401() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);

        login(staff.email(admin), "Wrong-Password-1", admin.facilityId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    /** The credential's facility is part of the lookup: the right password at another facility is a miss. */
    @Test
    void login_atAnotherFacility_is401() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);
        long other = staff.verifiedClinic();

        login(staff.email(admin), PASSWORD, other).andExpect(status().isUnauthorized());
    }

    @Test
    void login_toAnUnverifiedFacility_is403() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = member(clinic, StaffType.ADMIN);
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", clinic);

        login(staff.email(admin), PASSWORD, clinic)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }

    /** AUTH-R11: a credential whose grants are all revoked gets no token, and the same 401. */
    @Test
    void login_withNoActiveGrant_isTheUniform401() throws Exception {
        Member nurse = member(staff.verifiedClinic(), StaffType.NURSE);
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'revoked' WHERE id = ?",
                nurse.grantId());

        login(staff.email(nurse), PASSWORD, nurse.facilityId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void login_locksAfterFiveFailures() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);
        for (int i = 0; i < 5; i++) {
            login(staff.email(admin), "Wrong-Password-" + i, admin.facilityId()).andExpect(status().isUnauthorized());
        }

        login(staff.email(admin), PASSWORD, admin.facilityId())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void tokenFromFacilityA_cannotReadFacilityBUser() throws Exception {
        Member a = member(staff.verifiedClinic(), StaffType.ADMIN);
        Member b = member(staff.verifiedClinic(), StaffType.ADMIN);
        String token = json(login(staff.email(a), PASSWORD, a.facilityId())).get("token").asText();

        mockMvc.perform(get("/api/v1/users/{id}", b.userId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    /** AUTH-R21: refresh re-reads ACTIVE grants, so a revoked type is gone from the next token. */
    @Test
    void refresh_afterRevoke_dropsTheRevokedType() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = member(clinic, StaffType.ADMIN);
        long doctorGrant = jdbc.queryForObject("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, "
                + "status, specialty) VALUES (?, ?, ?, 'DOCTOR', 'ACTIVE', 'GP') RETURNING id", Long.class,
                admin.personId(), clinic, admin.userId());
        staff.active(clinic, StaffType.ADMIN); // a second admin, so the doctor grant can go
        Cookie refresh = refreshCookie(login(staff.email(admin), PASSWORD, clinic).andExpect(status().isOk()).andReturn());

        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'revoked' WHERE id = ?", doctorGrant);

        JsonNode body = json(mockMvc.perform(post("/api/v1/auth/refresh").cookie(refresh)).andExpect(status().isOk()));
        ParsedToken parsed = jwtService.parse(body.get("access_token").asText());
        assertThat(((ParsedToken.Staff) parsed).user().staffTypes()).containsExactly(StaffType.ADMIN);
    }

    @Test
    void refresh_whenFacilitySuspended_is403() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = member(clinic, StaffType.ADMIN);
        Cookie refresh = refreshCookie(login(staff.email(admin), PASSWORD, clinic).andReturn());
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", clinic);

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refresh))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }

    @Test
    void refresh_whenCredentialDeactivated_is401() throws Exception {
        Member admin = member(staff.verifiedClinic(), StaffType.ADMIN);
        Cookie refresh = refreshCookie(login(staff.email(admin), PASSWORD, admin.facilityId()).andReturn());
        jdbc.update("UPDATE app_user SET active = false, password_hash = NULL WHERE id = ?", admin.userId());

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refresh))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void unauthenticatedRequestToProtectedEndpoint_is401() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/staff")).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidLoginBody_is400() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private ResultActions login(String email, String password, long facilityId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("email", email, "password", password, "facility_id", facilityId))));
    }

    static Cookie refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("carepath_refresh");
        assertThat(cookie).as("refresh cookie").isNotNull();
        return cookie;
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
