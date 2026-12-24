package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** STP-1, 6, 7 and 8: everyone's own account page, and changing their own password. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class MyAccountIT extends IntegrationTest {

    private static final String OLD = "Old-Password-1";
    private static final String NEW = "New-Password-2";
    private static final String CHANGE = "/api/v1/auth/change-password";
    private static final String PROFILE = "/api/v1/me/profile";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    PasswordEncoder encoder;

    private StaffFixtures staff;
    private long clinic;
    private Member admin;
    private Member nurse;

    /** What a sign-in or a change gives: the access token and the refresh cookie. */
    private record Session(String access, String refresh) {

        RequestPostProcessor auth() {
            return request -> {
                request.addHeader("Authorization", "Bearer " + access);
                return request;
            };
        }
    }

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        nurse = staff.active(clinic, StaffType.NURSE);
        staff.password(nurse, OLD, encoder);
        jdbc.update("UPDATE app_user SET full_name = 'Amira Admin' WHERE id = ?", admin.userId());
    }

    @Test
    void myProfile_isTheCallersOwn() throws Exception {
        String clinicName = jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, clinic);
        for (StaffType type : StaffType.values()) {
            Member member = staff.active(clinic, type);
            staff.alsoIn(staff.verifiedClinic(), member, type == StaffType.ADMIN ? StaffType.NURSE : StaffType.ADMIN);

            JsonNode profile = profile(member.auth());

            assertThat(fields(profile)).containsExactlyInAnyOrder("full_name", "email", "clinic_name", "roles");
            assertThat(profile.get("email").asText()).isEqualTo(staff.email(member));
            assertThat(profile.get("clinic_name").asText()).isEqualTo(clinicName);
            assertThat(profile.get("roles").findValuesAsText("staff_type")).containsExactly(type.name());
            assertThat(fields(profile.get("roles").get(0))).isSubsetOf("staff_type", "specialty", "joined_at");
        }
        mockMvc.perform(get(PROFILE).with(TestAuthentication.platformAdmin(1))).andExpect(status().isForbidden());
        mockMvc.perform(get(PROFILE)).andExpect(status().isUnauthorized());
    }

    @Test
    void theLastChange_namesTheLinksMaker() throws Exception {
        assertThat(profile(nurse.auth()).has("password_changed_at")).as("a login from before the dates were kept").isFalse();

        accept(link(nurse), NEW);
        assertThat(profile(nurse.auth()).get("password_link_by").asText()).isEqualTo("Amira Admin");

        change(login(NEW).auth(), NEW, OLD).andExpect(status().isOk());
        JsonNode own = profile(nurse.auth());
        assertThat(own.has("password_link_by")).isFalse();
        assertThat(OffsetDateTime.parse(own.get("password_changed_at").asText()))
                .isAfter(OffsetDateTime.now().minusMinutes(1));

        send(admin.auth(), "/api/v1/clinic/staff/people/" + nurse.personId() + "/remove", Map.of("reason", "left"));
        accept(json(send(admin.auth(), "/api/v1/clinic/staff/people/" + nurse.personId() + "/invite",
                Map.of("staff_types", List.of("NURSE")))), NEW);
        assertThat(profile(nurse.auth()).get("password_link_by").asText()).isEqualTo("Amira Admin");
    }

    @Test
    void afterAFirstInvite_onlyTheDate() throws Exception {
        Member invited = staff.pending(clinic, StaffType.NURSE);
        JsonNode invite = json(mockMvc.perform(post("/api/v1/users/{id}/invite", invited.userId()).with(admin.auth())));
        accept(invite, NEW);

        JsonNode profile = profile(invited.auth());
        assertThat(profile.has("password_changed_at")).isTrue();
        assertThat(profile.has("password_link_by")).isFalse();
    }

    @Test
    void changingIt_keepsThisSession_andEndsTheOthers() throws Exception {
        Session here = login(OLD);
        Session elsewhere = login(OLD);
        profile(here.auth());
        profile(elsewhere.auth());

        Session fresh = session(change(here.auth(), OLD, NEW).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.expires_in").isNumber()));

        assertThat(profile(fresh.auth()).get("email").asText()).isEqualTo(staff.email(nurse));
        for (Session ended : List.of(here, elsewhere)) {
            mockMvc.perform(get(PROFILE).with(ended.auth())).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
            refresh(ended).andExpect(status().isUnauthorized());
        }
        refresh(fresh).andExpect(status().isOk());
        signIn(OLD).andExpect(status().isUnauthorized());
        signIn(NEW).andExpect(status().isOk());
    }

    /** STP-7: a device whose renewal answer was lost comes back with a used cookie. That is not a theft of the new session. */
    @Test
    void aDeviceLeftBehind_cannotEndTheNewSession() throws Exception {
        Session phone = login(OLD);
        refresh(phone).andExpect(status().isOk());

        Session fresh = session(change(login(OLD).auth(), OLD, NEW).andExpect(status().isOk()));
        refresh(phone).andExpect(status().isUnauthorized());
        Session next = session(refresh(fresh).andExpect(status().isOk()));
        refresh(phone).andExpect(status().isUnauthorized());
        refresh(next).andExpect(status().isOk());
    }

    @Test
    void aWrongCurrentPassword_is400_andChangesNothing() throws Exception {
        Session here = login(OLD);
        for (int i = 0; i < 5; i++) {
            change(here.auth(), "Not-My-Password", NEW).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_WRONG"));
        }
        change(here.auth(), OLD, NEW).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        profile(here.auth());
        signIn(OLD).andExpect(status().isOk());
    }

    @Test
    void anOpenPasswordLink_stopsWorking() throws Exception {
        JsonNode link = link(nurse);
        change(login(OLD).auth(), OLD, NEW).andExpect(status().isOk());

        use(link, "Another-Pass-3").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVITE_INVALID"));
    }

    /** Review Focus 1. The mock principal holds version 0 and skips the filter, so this is the check under the lock. */
    @Test
    void aSessionFromBeforeTheChange_cannotChangeItAgain() throws Exception {
        change(nurse.auth(), OLD, NEW).andExpect(status().isOk());
        for (String current : List.of(NEW, "Not-My-Password")) {
            change(nurse.auth(), current, "Another-Pass-3").andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        }
        signIn(NEW).andExpect(status().isOk());
    }

    @Test
    void twoChangesAtOnce_leaveOneSession() throws Exception {
        Session here = login(OLD);
        // The limiter's first connection since the start is made by one caller; a second one meanwhile gets a 503.
        change(here.auth(), "Not-My-Password", NEW).andExpect(status().isBadRequest());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<MockHttpServletResponse> answers = new ArrayList<>();
        try {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            for (String wanted : List.of(NEW, "Another-Pass-3")) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return change(here.auth(), OLD, wanted).andReturn().getResponse();
                }));
            }
            start.countDown();
            for (Future<MockHttpServletResponse> call : calls) {
                answers.add(call.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(answers).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 401);
        for (MockHttpServletResponse answer : answers) {
            if (answer.getStatus() == 401) {
                assertThat(answer.getContentAsString()).contains("SESSION_REVOKED");
            }
        }
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE id = ?", Integer.class,
                nurse.userId())).isEqualTo(1);
    }

    @Test
    void aBadNewPassword_is400(CapturedOutput output) throws Exception {
        String arabic = "\u0643".repeat(37);
        for (String bad : List.of("Short-7", arabic)) {
            String answer = change(nurse.auth(), OLD, bad).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR")).andReturn().getResponse()
                    .getContentAsString();
            assertThat(answer).doesNotContain(OLD).doesNotContain(bad);
        }
        change(nurse.auth(), OLD, NEW).andExpect(status().isOk());
        assertThat(output.getAll()).doesNotContain(OLD).doesNotContain(NEW).doesNotContain("Short-7")
                .doesNotContain(arabic);
    }

    @Test
    void aClinicInReview() throws Exception {
        long inReview = PlatformFixtures.facility(jdbc, "PENDING");
        Member owner = staff.active(inReview, StaffType.ADMIN);
        staff.password(owner, OLD, encoder);

        profile(owner.auth());
        change(owner.auth(), OLD, NEW).andExpect(status().isOk());
    }

    private JsonNode profile(RequestPostProcessor auth) throws Exception {
        return json(mockMvc.perform(get(PROFILE).with(auth)).andExpect(status().isOk()));
    }

    private ResultActions change(RequestPostProcessor auth, String current, String wanted) throws Exception {
        return send(auth, CHANGE, Map.of("current_password", current, "new_password", wanted));
    }

    private JsonNode link(Member member) throws Exception {
        return json(mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/password-link", member.personId())
                .with(admin.auth())).andExpect(status().isCreated()));
    }

    private void accept(JsonNode link, String password) throws Exception {
        use(link, password).andExpect(status().isOk());
    }

    private ResultActions use(JsonNode link, String password) throws Exception {
        return open("/api/v1/auth/accept-invite", Map.of("token", InviteIT.token(link), "password", password));
    }

    private Session login(String password) throws Exception {
        return session(signIn(password).andExpect(status().isOk()));
    }

    private ResultActions signIn(String password) throws Exception {
        return open("/api/v1/auth/login", Map.of("email", staff.email(nurse), "password", password,
                "facility_id", clinic));
    }

    private ResultActions refresh(Session session) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("carepath_refresh", session.refresh())));
    }

    private Session session(ResultActions actions) throws Exception {
        JsonNode body = json(actions);
        return new Session(body.get(body.has("token") ? "token" : "access_token").asText(),
                actions.andReturn().getResponse().getCookie("carepath_refresh").getValue());
    }

    private ResultActions open(String path, Map<String, Object> body) throws Exception {
        return send(request -> request, path, body);
    }

    private ResultActions send(RequestPostProcessor auth, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post(path).with(auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
