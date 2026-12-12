package eg.wmsolutions.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eg.wmsolutions.hospital.identity.HospitalBootstrap;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** A production install from nothing: first hospital and admin, the admin's password, then staff accounts. */
class FirstRunIT extends IntegrationTestBase {
    @Autowired MockMvc mvc;
    @Autowired HospitalBootstrap bootstrap;

    private ResultActions setPassword(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/password/setup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}"));
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private Cookie session(MvcResult r) {
        for (Cookie c : r.getResponse().getCookies()) {
            if (c.getName().equals("cp_at")) {
                return c;
            }
        }
        throw new AssertionError("no access cookie");
    }

    @Test
    void aNewInstallGetsItsAdminAndStaff() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        String adminName = "boss-" + s;
        HospitalBootstrap.Result r = bootstrap.create("مستشفى النور " + s, adminName);
        login(adminName, "Clinic-Pass-2026").andExpect(status().isUnauthorized()); // no password yet

        setPassword(r.setupToken(), "short").andExpect(status().isUnprocessableEntity());
        setPassword(r.setupToken(), "Clinic-Pass-2026").andExpect(status().isNoContent());
        setPassword(r.setupToken(), "Other-Pass-2026").andExpect(status().isUnauthorized()); // single use
        Cookie admin = session(login(adminName, "Clinic-Pass-2026").andExpect(status().isNoContent()).andReturn());

        String created = mvc.perform(post("/api/v1/admin/users").with(csrf()).cookie(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nurse-" + s + "\",\"fullName\":\"منى عادل\",\"departments\":[\"NURSE\"]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String nurseId = JsonPath.read(created, "$.user.id");
        setPassword(JsonPath.read(created, "$.setupToken"), "Ward-Pass-2026").andExpect(status().isNoContent());
        Cookie nurse = session(login("nurse-" + s, "Ward-Pass-2026").andExpect(status().isNoContent()).andReturn());

        // Forgotten password: a new link; the old password works until the link is used.
        String link = mvc.perform(post("/api/v1/admin/users/" + nurseId + "/setup-link").with(csrf()).cookie(admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        login("nurse-" + s, "Ward-Pass-2026").andExpect(status().isNoContent());
        setPassword(JsonPath.read(link, "$.setupToken"), "Ward-Pass-2027").andExpect(status().isNoContent());
        login("nurse-" + s, "Ward-Pass-2026").andExpect(status().isUnauthorized());
        login("nurse-" + s, "Ward-Pass-2027").andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/admin/users/" + nurseId + "/setup-link").with(csrf()).cookie(nurse)).andExpect(status().isForbidden());
        List<String> names = JsonPath.read(mvc.perform(get("/api/v1/admin/users").cookie(admin)).andReturn().getResponse().getContentAsString(),
                "$.items[*].username");
        assertThat(names).containsExactlyInAnyOrder(adminName, "nurse-" + s);

        assertThatThrownBy(() -> bootstrap.create("مستشفى تاني", adminName)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bootstrap.create(" ", "x" + s)).isInstanceOf(IllegalArgumentException.class);
    }
}
