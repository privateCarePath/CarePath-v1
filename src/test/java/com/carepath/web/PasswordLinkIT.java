package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.service.InviteService;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** STP-5 to 9: an administrator hands a staff member a link to set a new password. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PasswordLinkIT extends IntegrationTest {

    private static final String OLD = "Old-Password-1";
    private static final String NEW = "New-Password-2";
    private static final String URL_PATTERN = "^https://app\\.carepath\\.test/new-password#token=[A-Za-z0-9_-]{43}$";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    InviteService invites;

    private StaffFixtures staff;
    private long clinic;
    private Member admin;
    private Member nurse;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        nurse = staff.active(clinic, StaffType.NURSE);
        staff.password(nurse, OLD, encoder);
    }

    @Test
    void forgottenPassword_theWholePath() throws Exception {
        var before = login(nurse, OLD).andExpect(status().isOk()).andReturn().getResponse();
        String oldToken = mapper.readTree(before.getContentAsString()).get("token").asText();
        Cookie oldCookie = before.getCookie("carepath_refresh");
        assertThat(oldCookie).isNotNull();

        String token = token(link(admin.auth(), nurse.personId()).andExpect(status().isCreated()));
        login(nurse, OLD).andExpect(status().isOk());

        use(token, NEW).andExpect(status().isOk());

        login(nurse, OLD).andExpect(status().isUnauthorized());
        login(nurse, NEW).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/{id}", nurse.userId()).header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(oldCookie)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForList("SELECT staff_type || ' ' || status FROM staff_role WHERE person_id = ?",
                String.class, nurse.personId())).containsExactly("NURSE ACTIVE");
        assertThat(jdbc.queryForObject("SELECT password_link_by FROM app_user WHERE id = ?", Long.class, nurse.userId()))
                .isEqualTo(admin.userId());
    }

    /** Review Focus 5: used, late, replaced, removed and roleless all read the same. */
    @Test
    void theLink_worksOnce_forADay() throws Exception {
        JsonNode first = json(link(admin.auth(), nurse.personId()).andExpect(status().isCreated()));
        assertThat(OffsetDateTime.parse(first.get("expires_at").asText()))
                .isBetween(OffsetDateTime.now().plusHours(23), OffsetDateTime.now().plusHours(25));
        String used = token(first);
        use(used, NEW).andExpect(status().isOk());
        JsonNode refusal = refused(used);
        assertThat(refusal.get("code").asText()).isEqualTo("INVITE_INVALID");

        String replaced = token(link(admin.auth(), nurse.personId()));
        String late = token(link(admin.auth(), nurse.personId()));
        assertThat(refused(replaced)).isEqualTo(refusal);
        jdbc.update("UPDATE invite_token SET expires_at = now() - interval '1 second' WHERE user_id = ? "
                + "AND used_at IS NULL AND superseded_at IS NULL", nurse.userId());
        assertThat(refused(late)).isEqualTo(refusal);

        String afterRemoval = token(link(admin.auth(), nurse.personId()));
        act("/api/v1/clinic/staff/people/" + nurse.personId() + "/remove").andExpect(status().isNoContent());
        assertThat(refused(afterRemoval)).isEqualTo(refusal);

        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        String afterRevoke = token(link(admin.auth(), desk.personId()));
        act("/api/v1/clinic/staff/" + desk.grantId() + "/revoke").andExpect(status().isNoContent());
        assertThat(refused(afterRevoke)).isEqualTo(refusal);
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE id = ?", Integer.class, desk.userId()))
                .isZero();
    }

    @Test
    void usingIt_clearsASignInLock() throws Exception {
        for (int i = 0; i < 6; i++) {
            login(nurse, "wrong-password");
        }
        login(nurse, OLD).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        use(token(link(admin.auth(), nurse.personId())), NEW).andExpect(status().isOk());

        login(nurse, NEW).andExpect(status().isOk());
    }

    @Test
    void notForYourself_butForAnotherAdministrator() throws Exception {
        link(admin.auth(), admin.personId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OWN_PASSWORD_LINK"));
        link(admin.auth(), staff.active(clinic, StaffType.ADMIN).personId()).andExpect(status().isCreated());
    }

    @Test
    void noActiveRole_is404() throws Exception {
        List<Long> people = List.of(staff.member(clinic, StaffType.NURSE, "REJECTED", true).personId(),
                staff.pending(clinic, StaffType.NURSE).personId(),
                staff.active(staff.verifiedClinic(), StaffType.NURSE).personId(), 999_999_999L);
        for (long person : people) {
            link(admin.auth(), person).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_FOUND"));
        }
    }

    @Test
    void onlyAnAdministrator() throws Exception {
        for (StaffType type : List.of(StaffType.DOCTOR, StaffType.NURSE, StaffType.RECEPTIONIST)) {
            link(staff.active(clinic, type).auth(), nurse.personId()).andExpect(status().isForbidden());
        }
        link(TestAuthentication.platformAdmin(1), nurse.personId()).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/password-link", nurse.personId()))
                .andExpect(status().isUnauthorized());
        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", clinic);
        link(admin.auth(), nurse.personId()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }

    @Test
    void isNeverLogged_andNoStore(CapturedOutput output) throws Exception {
        ResultActions made = link(admin.auth(), nurse.personId())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        String token = token(made);

        assertThat(json(made).get("invite_url").asText()).matches(URL_PATTERN);
        use(token, NEW).andExpect(status().isOk());
        assertThat(output.getAll()).doesNotContain(token).doesNotContain(NEW);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invite_token WHERE token_hash = ?", Integer.class, token))
                .isZero();
    }

    /** Verifying a clinic gives its open invites a full lifetime again; a password link stays at a day. */
    @Test
    void verifyingAClinic_doesNotExtendIt() throws Exception {
        Member invited = staff.pending(clinic, StaffType.DOCTOR);
        long invite = staff.openInvite(invited);
        link(admin.auth(), nurse.personId()).andExpect(status().isCreated());

        assertThat(invites.extendOpen(clinic)).isEqualTo(1);

        assertThat(expiry("id = " + invite)).isAfter(OffsetDateTime.now().plusHours(71));
        assertThat(expiry("user_id = " + nurse.userId())).isBefore(OffsetDateTime.now().plusHours(25));
    }

    private OffsetDateTime expiry(String where) {
        return jdbc.queryForObject("SELECT expires_at FROM invite_token WHERE " + where, OffsetDateTime.class);
    }

    private ResultActions link(RequestPostProcessor auth, long person) throws Exception {
        return mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/password-link", person).with(auth));
    }

    private ResultActions act(String path) throws Exception {
        return mockMvc.perform(post(path).with(admin.auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"left\"}"));
    }

    private ResultActions login(Member member, String password) throws Exception {
        return send("/api/v1/auth/login", Map.of("email", staff.email(member), "password", password,
                "facility_id", clinic));
    }

    private ResultActions use(String token, String password) throws Exception {
        return send("/api/v1/auth/accept-invite", Map.of("token", token, "password", password));
    }

    private JsonNode refused(String token) throws Exception {
        ObjectNode body = (ObjectNode) json(use(token, "Another-Pass-3").andExpect(status().isBadRequest()));
        body.remove("timestamp");
        return body;
    }

    private ResultActions send(String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private String token(ResultActions made) throws Exception {
        return token(json(made));
    }

    private static String token(JsonNode made) {
        return InviteIT.token(made);
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
