package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import eg.wmsolutions.hospital.adt.Bed;
import eg.wmsolutions.hospital.adt.BedRepository;
import eg.wmsolutions.hospital.adt.BedStatus;
import eg.wmsolutions.hospital.adt.Ward;
import eg.wmsolutions.hospital.adt.WardRepository;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import jakarta.servlet.http.Cookie;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

class SecurityFlowIT extends IntegrationTestBase {
    private static final String PASSWORD = "Strong-Pass-123"; // gitleaks:allow (test-only password)

    @Autowired MockMvc mvc;
    @Autowired HospitalService hospitals;
    @Autowired AppUserRepository users;
    @Autowired WardRepository wards;
    @Autowired BedRepository beds;
    @Autowired PasswordEncoder encoder;

    private String suffix;
    private UUID otherHospitalBed;

    @BeforeEach
    void seed() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID a = hospitals.create("A " + suffix).getId();
        UUID b = hospitals.create("B " + suffix).getId();
        user(a, "nurse-" + suffix, Department.NURSE);
        user(a, "reception-" + suffix, Department.RECEPTION);
        user(a, "admin-" + suffix, Department.ADMIN);
        user(b, "admin-b-" + suffix, Department.ADMIN);
        Ward wa = wards.save(new Ward(a, "جراحة", "2"));
        beds.save(new Bed(a, wa.getId(), "A1-" + suffix, "FIRST", BedStatus.FREE));
        Ward wb = wards.save(new Ward(b, "باطنة", "3"));
        otherHospitalBed = beds.save(new Bed(b, wb.getId(), "B1-" + suffix, "FIRST", BedStatus.FREE)).getId();
    }

    private void user(UUID hospital, String username, Department d) {
        AppUser u = new AppUser(hospital, username, username, EnumSet.of(d));
        u.setPasswordHash(encoder.encode(PASSWORD));
        users.save(u);
    }

    private Cookie[] login(String username, String password) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isNoContent()).andReturn();
        return r.getResponse().getCookies();
    }

    private static Cookie cookie(Cookie[] cookies, String name) {
        for (Cookie c : cookies) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        throw new AssertionError("missing cookie " + name);
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/wards")).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordGivesOneGenericMessage() throws Exception {
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nurse-" + suffix + "\",\"password\":\"nope-nope-1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nobody-" + suffix + "\",\"password\":\"nope-nope-1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void loginWithoutCsrfIsRejected() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nurse-" + suffix + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void meReturnsOnlyTheDepartmentsPermissions() throws Exception {
        Cookie at = cookie(login("nurse-" + suffix, PASSWORD), "cp_at");
        mvc.perform(get("/api/v1/me").cookie(at))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.department").value("NURSE"))
                .andExpect(jsonPath("$.permissions.NURSING").exists())
                .andExpect(jsonPath("$.permissions.PAYMENTS").doesNotExist());
    }

    @Test
    void permissionMatrixIsEnforcedOnTheServer() throws Exception {
        Cookie nurse = cookie(login("nurse-" + suffix, PASSWORD), "cp_at");
        mvc.perform(get("/api/v1/admin/users").cookie(nurse)).andExpect(status().isForbidden());

        Cookie reception = cookie(login("reception-" + suffix, PASSWORD), "cp_at");
        mvc.perform(get("/api/v1/wards").cookie(reception)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].beds[0].code").value("A1-" + suffix));
    }

    @Test
    void anotherHospitalsRecordsAre404() throws Exception {
        Cookie reception = cookie(login("reception-" + suffix, PASSWORD), "cp_at");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/beds/" + otherHospitalBed + "/status")
                        .with(csrf()).cookie(reception).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CLEANING\"}"))
                .andExpect(status().isNotFound());

        Cookie adminA = cookie(login("admin-" + suffix, PASSWORD), "cp_at");
        String body = mvc.perform(get("/api/v1/admin/users").cookie(adminA)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("nurse-" + suffix).doesNotContain("admin-b-" + suffix);
    }

    @Test
    void reusingARotatedRefreshTokenEndsTheSignIn() throws Exception {
        Cookie first = cookie(login("nurse-" + suffix, PASSWORD), "cp_rt");
        MvcResult rotated = mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(first)).andExpect(status().isNoContent()).andReturn();
        Cookie second = cookie(rotated.getResponse().getCookies(), "cp_rt");

        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(first)).andExpect(status().isUnauthorized());
        // The whole family is now revoked, including the newest token.
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(second)).andExpect(status().isUnauthorized());
    }

    @Test
    void accountLocksAfterFiveWrongPasswords() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"admin-" + suffix + "\",\"password\":\"wrong-pass-" + i + "\"}"));
        }
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin-" + suffix + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void securityHeadersAreSent() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("X-Frame-Options", "DENY"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Content-Security-Policy"));
    }
}
