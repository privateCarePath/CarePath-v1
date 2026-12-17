package com.carepath.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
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
import org.springframework.test.web.servlet.ResultActions;

/**
 * Disadvantage #4: while a clinic is PENDING its admins can join, sign in and refresh;
 * everyone else waits for verification. REJECTED and SUSPENDED clinics stay closed.
 */
@AutoConfigureMockMvc
class PendingClinicAdmissionIT extends IntegrationTest {

    private static final String PASSWORD = "Pending-Clinic-Pass-1";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private StaffFixtures staff;
    private long clinic;
    private Member admin;

    @BeforeEach
    void clinic() {
        staff = new StaffFixtures(jdbc);
        clinic = PlatformFixtures.completeFacility(jdbc, "VERIFIED");
        admin = staff.active(clinic, StaffType.ADMIN);
        staff.password(admin, PASSWORD, passwordEncoder);
    }

    @Test
    void admin_signsInWhilePending() throws Exception {
        moveTo("PENDING");
        login(admin).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void adminWhoIsAlsoADoctor_signsInWhilePending() throws Exception {
        jdbc.update("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, status, specialty) "
                + "VALUES (?, ?, ?, 'DOCTOR', 'ACTIVE', 'General Practice')", admin.personId(), clinic, admin.userId());
        moveTo("PENDING");
        login(admin).andExpect(status().isOk());
    }

    @Test
    void doctor_cannotSignInWhilePending() throws Exception {
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        staff.password(doctor, PASSWORD, passwordEncoder);
        moveTo("PENDING");
        refused(login(doctor));
    }

    @Test
    void adminInvite_whilePending_isAccepted() throws Exception {
        String token = invite("ADMIN");
        moveTo("PENDING");
        accept(token).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void staffInvite_whilePending_is403_andWorksAfterVerification() throws Exception {
        String token = invite("DOCTOR");
        moveTo("PENDING");
        refused(accept(token));

        moveTo("VERIFIED");
        accept(token).andExpect(status().isOk());
    }

    @Test
    void pendingRefresh_forAdmin_is200() throws Exception {
        moveTo("PENDING");
        Cookie cookie = AuthIT.refreshCookie(login(admin).andExpect(status().isOk()).andReturn());
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie)).andExpect(status().isOk());
    }

    @Test
    void rejectedWhileSignedIn_refreshIs403() throws Exception {
        moveTo("PENDING");
        Cookie cookie = AuthIT.refreshCookie(login(admin).andExpect(status().isOk()).andReturn());
        jdbc.update("UPDATE facility SET verification_status = 'REJECTED', rejection_reason = 'not real' WHERE id = ?",
                clinic);

        refused(mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie)));
        refused(login(admin));
    }

    @Test
    void suspendedClinic_adminLogin_is403() throws Exception {
        moveTo("SUSPENDED");
        refused(login(admin));
    }

    private void moveTo(String status) {
        jdbc.update("UPDATE facility SET verification_status = ? WHERE id = ?", status, clinic);
    }

    private ResultActions login(Member member) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("email", staff.email(member), "password", PASSWORD, "facility_id", clinic))));
    }

    /** An invite issued while the clinic is still verified; the test then moves the clinic. */
    private String invite(String type) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("full_name", "New Staff",
                "email", "staff-" + UUID.randomUUID() + "@example.test", "staff_types", List.of(type)));
        if (type.equals("DOCTOR")) {
            body.put("specialty", "General Practice");
        }
        String json = mockMvc.perform(post("/api/v1/users/invite").with(admin.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return InviteIT.token(objectMapper.readTree(json));
    }

    private ResultActions accept(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("token", token, "password", PASSWORD))));
    }

    private static void refused(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }
}
