package com.carepath.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Review focus 1 (A1 carry): a still-valid access token stops working on its next
 * request once the grant it names is revoked or its credential is deactivated.
 */
@AutoConfigureMockMvc
class SessionRevalidationIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService jwtService;

    @Test
    void revokedGrant_isRefusedOnTheNextRequest() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        String nurseToken = token(nurse, Set.of(StaffType.NURSE));

        call(nurseToken, nurse.userId()).andExpect(status().isOk()); // cached as valid

        mockMvc.perform(post("/api/v1/clinic/staff/{id}/revoke", nurse.grantId())
                        .header("Authorization", "Bearer " + token(admin, Set.of(StaffType.ADMIN)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"left\"}"))
                .andExpect(status().isNoContent());

        call(nurseToken, nurse.userId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    void deactivatedCredential_isRefused() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        jdbc.update("UPDATE app_user SET active = false, password_hash = NULL WHERE id = ?", nurse.userId());

        call(token(nurse, Set.of(StaffType.NURSE)), nurse.userId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    /** A token naming a type the person no longer holds is refused, even if another type is still active. */
    @Test
    void adminAndDoctor_losingDoctor_refusesTheOldToken() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        jdbc.update("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, status, specialty, "
                + "rejected_reason) VALUES (?, ?, ?, 'DOCTOR', 'REJECTED', 'GP', 'revoked')",
                admin.personId(), clinic, admin.userId());

        call(token(admin, Set.of(StaffType.ADMIN, StaffType.DOCTOR)), admin.userId())
                .andExpect(status().isUnauthorized());
        call(token(admin, Set.of(StaffType.ADMIN)), admin.userId()).andExpect(status().isOk());
    }

    @Test
    void aTokenForAnotherFacilitysCredential_isRefused() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        long otherClinic = staff.verifiedClinic();
        String forgedClinic = jwtService.issueStaff(nurse.userId(), otherClinic, nurse.personId(), Set.of(StaffType.NURSE), 0);

        mockMvc.perform(get("/api/v1/clinic/staff/pending").header("Authorization", "Bearer " + forgedClinic))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deactivatedOperator_isRefusedOnTheNextRequest() throws Exception {
        long operator = jdbc.queryForObject("INSERT INTO platform_admin (email, password_hash, active) "
                + "VALUES (?, 'x', false) RETURNING id", Long.class, "off-" + System.nanoTime() + "@example.test");

        mockMvc.perform(get("/api/v1/platform/facilities")
                        .header("Authorization", "Bearer " + jwtService.issuePlatformAdmin(operator)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mockMvc.perform(get("/api/v1/platform/facilities").param("status", "REJECTED")
                        .header("Authorization", "Bearer " + jwtService.issuePlatformAdmin(PlatformFixtures.seededAdminId(jdbc))))
                .andExpect(status().isOk());
    }

    /** Disadvantage #5: an admin who removes themselves loses the session on the next request. */
    @Test
    void removedPerson_isRefusedOnTheNextRequest() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member leaving = staff.active(clinic, StaffType.ADMIN);
        staff.active(clinic, StaffType.ADMIN);
        String token = token(leaving, Set.of(StaffType.ADMIN));
        call(token, leaving.userId()).andExpect(status().isOk()); // cached as valid

        mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/remove", leaving.personId())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"stepping down\"}"))
                .andExpect(status().isNoContent());

        call(token, leaving.userId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    /** STP-8: setting a password ends the sessions given for the old one, on their next request. */
    @Test
    void anOlderPasswordsToken_isRefusedOnTheNextRequest() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        String old = token(nurse, Set.of(StaffType.NURSE));
        call(old, nurse.userId()).andExpect(status().isOk()); // cached as valid

        mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + staff.inviteToken(nurse) + "\",\"password\":\"Brand-new-1\"}"))
                .andExpect(status().isOk());

        call(old, nurse.userId())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        call(jwtService.issueStaff(nurse.userId(), nurse.facilityId(), nurse.personId(), Set.of(StaffType.NURSE), 1),
                nurse.userId()).andExpect(status().isOk());
    }

    private ResultActions call(String token, long userId) throws Exception {
        return mockMvc.perform(get("/api/v1/users/{id}", userId).header("Authorization", "Bearer " + token));
    }

    private String token(Member member, Set<StaffType> types) {
        return jwtService.issueStaff(member.userId(), member.facilityId(), member.personId(), types, 0);
    }
}
