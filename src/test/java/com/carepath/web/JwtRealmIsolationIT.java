package com.carepath.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Review focus 5: real tokens on real A1 routes. Each chain admits only its own
 * realm's token; anything else, and any token that fails verification, is 401.
 */
@AutoConfigureMockMvc
class JwtRealmIsolationIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService jwtService;
    @Value("${carepath.security.jwt.secret}")
    private String secret;

    @Test
    void aStaffTokenReachesAStaffRoute() throws Exception {
        Member admin = admin();
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", bearer(staffToken(admin))))
                .andExpect(status().isOk());
    }

    @Test
    void aPlatformTokenReachesAPlatformRoute() throws Exception {
        mockMvc.perform(get("/api/v1/platform/facilities").param("status", "REJECTED")
                        .header("Authorization", bearer(jwtService.issuePlatformAdmin(PlatformFixtures.seededAdminId(jdbc)))))
                .andExpect(status().isOk());
    }

    @Test
    void platformTokenOnStaffRoute_is401() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/staff")
                        .header("Authorization", bearer(jwtService.issuePlatformAdmin(PlatformFixtures.seededAdminId(jdbc)))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void staffTokenOnPlatformRoute_is401() throws Exception {
        mockMvc.perform(get("/api/v1/platform/facilities").header("Authorization", bearer(staffToken(admin()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aPatientTokenOnStaffAndPlatformRoutes_is401() throws Exception {
        String patient = bearer(jwtService.issuePatient(1L, 0));
        for (String path : List.of("/api/v1/clinic/staff", "/api/v1/patients/1", "/api/v1/patients/1/portal-access",
                "/api/v1/platform/facilities")) {
            mockMvc.perform(get(path).header("Authorization", patient)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void staffAndPlatformTokensOnAPortalRoute_are401() throws Exception {
        for (String token : List.of(staffToken(admin()),
                jwtService.issuePlatformAdmin(PlatformFixtures.seededAdminId(jdbc)))) {
            for (String path : List.of("/api/v1/portal/me", "/api/v1/portal/visits", "/api/v1/portal/visits/1",
                    "/api/v1/portal/history.pdf")) {
                mockMvc.perform(get(path).header("Authorization", bearer(token))).andExpect(status().isUnauthorized());
            }
        }
    }

    /** A well-signed token for an account that does not exist, or has not finished setup. */
    @Test
    void aPatientTokenWithoutAnActiveAccount_is401() throws Exception {
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Mona Ali') RETURNING id", Long.class);
        long pending = jdbc.queryForObject("INSERT INTO patient_account (person_id) VALUES (?) RETURNING id",
                Long.class, person);
        for (long account : new long[] {pending, 9_999_999_999L}) {
            mockMvc.perform(get("/api/v1/portal/me").header("Authorization", bearer(jwtService.issuePatient(account, 0))))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void tokenSignedWithAnotherSecret_is401() throws Exception {
        Member admin = admin();
        JwtService foreign = new JwtService("a-completely-different-secret-32-bytes-longX", Duration.ofMinutes(5));
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", bearer(foreign.issueStaff(
                        admin.userId(), admin.facilityId(), admin.personId(), Set.of(StaffType.ADMIN), 0))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredToken_is401() throws Exception {
        Member admin = admin();
        JwtService expired = new JwtService(secret, Duration.ofSeconds(-60));
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", bearer(expired.issueStaff(
                        admin.userId(), admin.facilityId(), admin.personId(), Set.of(StaffType.ADMIN), 0))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tamperedClaims_is401() throws Exception {
        String[] parts = staffToken(admin()).split("\\.");
        String tampered = parts[0] + "." + (parts[1].charAt(0) == 'A' ? 'B' : 'A') + parts[1].substring(1) + "." + parts[2];
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", bearer(tampered)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aNonBearerHeader_isAnonymous_401() throws Exception {
        mockMvc.perform(get("/api/v1/clinic/staff").header("Authorization", "Basic Zm9vOmJhcg=="))
                .andExpect(status().isUnauthorized());
    }

    private Member admin() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        return staff.active(staff.verifiedClinic(), StaffType.ADMIN);
    }

    private String staffToken(Member member) {
        return jwtService.issueStaff(member.userId(), member.facilityId(), member.personId(), Set.of(member.type()), 0);
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
