package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.carepath.domain.StaffType;
import com.carepath.mail.MailNotSentException;
import com.carepath.support.IntegrationTest;
import com.carepath.support.RecordingMail;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** SER-3 to 10: a forgotten password is reset with a link sent to a confirmed email. */
@AutoConfigureMockMvc
@Import(RecordingMail.Config.class)
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetIT extends IntegrationTest {

    private static final String OLD = "Old-Password-1";
    private static final String NEW = "New-Password-2";
    private static final Pattern LINK =
            Pattern.compile("(?m)^https://app\\.carepath\\.test/reset-password#token=([A-Za-z0-9_-]{43})$");

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    RecordingMail mail;
    @Autowired
    @Qualifier("mailExecutor")
    ThreadPoolTaskExecutor mailExecutor;

    private final CountDownLatch release = new CountDownLatch(1);
    private StaffFixtures staff;
    private long clinic;
    private Member nurse;

    @BeforeEach
    void setUp() {
        mail.reset();
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        nurse = confirmed(staff.active(clinic, StaffType.NURSE));
    }

    @AfterEach
    void freeThePool() throws Exception {
        release.countDown();
        settle();
    }

    @Test
    void aConfirmedPerson_getsALink_andItSetsThePassword(CapturedOutput output) throws Exception {
        var before = login(nurse, OLD).andExpect(status().isOk()).andReturn().getResponse();
        String oldToken = mapper.readTree(before.getContentAsString()).get("token").asText();
        Cookie oldCookie = before.getCookie("carepath_refresh");
        // In use, so the server remembers the session: the reset must reach that memory too.
        mockMvc.perform(get("/api/v1/me/profile").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isOk());
        for (int i = 0; i < 6; i++) {
            login(nurse, "wrong-password");
        }
        login(nurse, OLD).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        String token = newLink(nurse);
        String text = mail.to(staff.email(nurse)).getFirst().text();
        assertThat(text).contains(jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, clinic))
                .doesNotContain("Staff Person", "NURSE");
        Double minutes = jdbc.queryForObject("SELECT extract(epoch FROM expires_at - now()) / 60 "
                + "FROM password_reset_link WHERE user_id = ?", Double.class, nurse.userId());
        assertThat(minutes).isBetween(59.0, 60.0);

        var used = use(token, NEW).andExpect(status().isNoContent()).andReturn().getResponse();
        assertThat(used.getCookies()).as("it gives no session").allMatch(c -> c.getMaxAge() == 0);

        login(nurse, NEW).andExpect(status().isOk());
        login(nurse, OLD).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/me/profile").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(oldCookie)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForMap("SELECT password_link_by, password_changed_at FROM app_user WHERE id = ?",
                nurse.userId())).containsEntry("password_link_by", null)
                .hasEntrySatisfying("password_changed_at", at -> assertThat(at).isNotNull());
        assertThat(output.getAll()).doesNotContain(token, NEW, staff.email(nurse));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_link WHERE token_hash = ?", Integer.class,
                token)).isZero();
    }

    /** Review Focus 5: the page says that saving signs out whoever is signed in there. */
    @Test
    void aColleagueSignedInOnThatBrowser_isSignedOut_byTheResetItself() throws Exception {
        Member colleague = confirmed(staff.active(clinic, StaffType.DOCTOR));
        Cookie theirs = login(colleague, OLD).andExpect(status().isOk()).andReturn().getResponse()
                .getCookie("carepath_refresh");
        String token = newLink(nurse);
        String path = "/api/v1/auth/reset-password";

        // A dead link changes nothing for them.
        mockMvc.perform(MockMvcRequestBuilders.post(path).cookie(theirs).contentType("application/json")
                .content("{\"token\":\"dead\",\"password\":\"" + NEW + "\"}")).andExpect(status().isBadRequest());
        theirs = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(theirs))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("carepath_refresh");

        Cookie cleared = mockMvc.perform(MockMvcRequestBuilders.post(path).cookie(theirs).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("token", token, "password", NEW))))
                .andExpect(status().isNoContent()).andReturn().getResponse().getCookie("carepath_refresh");

        assertThat(cleared.getMaxAge()).isZero();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/refresh").cookie(theirs))
                .andExpect(status().isUnauthorized());
        login(colleague, OLD).andExpect(status().isOk());
    }

    /** SER-3, 4 and Review Focus 3: who is known, confirmed or still working here shows in nothing. */
    @Test
    void everyoneElse_getsTheSameAnswer_andNoMail() throws Exception {
        MockHttpServletResponse known = ask(clinic, staff.email(nurse)).andReturn().getResponse();
        settle();
        assertThat(known.getStatus()).isEqualTo(202);
        assertThat(known.getContentAsString()).isEmpty();
        assertThat(mail.to(staff.email(nurse))).hasSize(1);

        Member unconfirmed = staff.active(clinic, StaffType.DOCTOR);
        Member removed = confirmed(staff.active(clinic, StaffType.DOCTOR));
        jdbc.update("UPDATE app_user SET active = FALSE WHERE id = ?", removed.userId());
        Member roleless = confirmed(staff.member(clinic, StaffType.NURSE, "REJECTED", true));
        Member elsewhere = confirmed(staff.active(staff.verifiedClinic(), StaffType.NURSE));
        long suspended = staff.verifiedClinic();
        Member atSuspended = confirmed(staff.active(suspended, StaffType.ADMIN));
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", suspended);
        long pending = staff.verifiedClinic();
        Member notYet = confirmed(staff.active(pending, StaffType.NURSE));
        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", pending);

        Map<String, Long> others = new LinkedHashMap<>();
        others.put("nobody@example.test", clinic);
        others.put(staff.email(unconfirmed), clinic);
        others.put(staff.email(removed), clinic);
        others.put(staff.email(roleless), clinic);
        others.put(staff.email(elsewhere), clinic);
        others.put(staff.email(atSuspended), suspended);
        others.put(staff.email(notYet), pending);
        others.put("someone@example.test", 999_999_999L);
        for (var other : others.entrySet()) {
            MockHttpServletResponse answer = ask(other.getValue(), other.getKey()).andReturn().getResponse();
            settle();
            assertThat(answer.getStatus()).as(other.getKey()).isEqualTo(202);
            assertThat(answer.getContentAsString()).as(other.getKey()).isEmpty();
            assertThat(headers(answer)).as(other.getKey()).isEqualTo(headers(known));
            assertThat(mail.to(other.getKey())).as(other.getKey()).isEmpty();
        }
    }

    /** Review Focus 1: the answer never waits for the provider. */
    @Test
    void theAnswerDoesNotWaitForTheMail() throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        mail.before(() -> {
            sending.countDown();
            waitForRelease();
        });
        ask(clinic, staff.email(nurse)).andExpect(status().isAccepted());
        assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(mail.to(staff.email(nurse))).as("still on its way").isEmpty();
        // Nothing is held meanwhile: not the login's row, not its sign-in.
        login(nurse, OLD).andExpect(status().isOk());
        jdbc.update("SET lock_timeout = '2s'; UPDATE app_user SET full_name = full_name WHERE id = " + nurse.userId()
                + "; RESET lock_timeout");
        release.countDown();
        settle();
        assertThat(mail.to(staff.email(nurse))).hasSize(1);
    }

    @Test
    void whenTheMailFails_onlyTheLogKnows_byNumber(CapturedOutput output) throws Exception {
        mail.before(() -> {
            throw new MailNotSentException("http-429");
        });
        ask(clinic, staff.email(nurse)).andExpect(status().isAccepted()).andExpect(content().string(""));
        settle();
        assertThat(output.getAll()).contains("user #" + nurse.userId(), "http-429").doesNotContain(staff.email(nurse));
    }

    /** A flood keeps the server's memory and its threads: past the queue, requests are dropped. */
    @Test
    void aFullQueue_dropsTheRequest_withTheSameAnswer(CapturedOutput output) throws Exception {
        CountDownLatch busy = new CountDownLatch(2);
        for (int i = 0; i < 2; i++) {
            mailExecutor.execute(() -> {
                busy.countDown();
                waitForRelease();
            });
        }
        assertThat(busy.await(10, TimeUnit.SECONDS)).isTrue();
        CountDownLatch queued = new CountDownLatch(100);
        for (int i = 0; i < 100; i++) {
            mailExecutor.execute(queued::countDown);
        }
        ask(clinic, staff.email(nurse)).andExpect(status().isAccepted()).andExpect(content().string(""));
        assertThat(output.getAll()).contains("queue is full").doesNotContain(staff.email(nurse));
        release.countDown();
        assertThat(queued.await(10, TimeUnit.SECONDS)).isTrue();
        settle();
        assertThat(mail.to(staff.email(nurse))).isEmpty();
    }

    /** SER-6 and Review Focus 2: a stranger who keeps asking kills neither the real link nor an administrator's. */
    @Test
    void askingAgain_killsNoLink() throws Exception {
        String admins = staff.inviteToken(nurse);
        jdbc.update("UPDATE invite_token SET purpose = 'PASSWORD' WHERE user_id = ?", nurse.userId());
        String first = newLink(nurse);
        newLink(nurse);
        newLink(nurse);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invite_token WHERE user_id = ? AND used_at IS NULL "
                + "AND superseded_at IS NULL", Integer.class, nurse.userId())).isEqualTo(1);
        use(first, NEW).andExpect(status().isNoContent());
        login(nurse, NEW).andExpect(status().isOk());

        // SER-7: an administrator's link still open is closed by the reset.
        post("/api/v1/auth/accept-invite", Map.of("token", admins, "password", "Third-Password-3"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anAdministratorsLink_worksAfterAsking() throws Exception {
        String admins = staff.inviteToken(nurse);
        jdbc.update("UPDATE invite_token SET purpose = 'PASSWORD' WHERE user_id = ?", nurse.userId());
        String asked = newLink(nurse);
        post("/api/v1/auth/accept-invite", Map.of("token", admins, "password", NEW)).andExpect(status().isOk());
        refused(asked);
    }

    @Test
    void aLinkWorksOnce() throws Exception {
        String first = newLink(nurse);
        String second = newLink(nurse);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> one = () -> {
                start.await();
                return use(first, NEW).andReturn().getResponse().getStatus();
            };
            var answers = List.of(pool.submit(one), pool.submit(one));
            start.countDown();
            assertThat(List.of(answers.get(0).get(), answers.get(1).get())).containsExactlyInAnyOrder(204, 400);
        }
        refused(first);
        refused(second);
        refused("not-a-real-token");
        login(nurse, NEW).andExpect(status().isOk());
    }

    @Test
    void anyNewPassword_endsTheLink() throws Exception {
        String token = newLink(nurse);
        String session = mapper.readTree(login(nurse, OLD).andReturn().getResponse().getContentAsString())
                .get("token").asText();
        mockMvc.perform(MockMvcRequestBuilders
                .post("/api/v1/auth/change-password").header("Authorization", "Bearer " + session)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("current_password", OLD, "new_password", NEW))))
                .andExpect(status().isOk());
        refused(token);
        login(nurse, NEW).andExpect(status().isOk());
    }

    /** Review Focus 4. */
    @Test
    void aRemovedPersonsLink_isRefused() throws Exception {
        String removed = newLink(nurse);
        jdbc.update("UPDATE app_user SET active = FALSE WHERE id = ?", nurse.userId());
        refused(removed);

        Member doctor = confirmed(staff.active(clinic, StaffType.DOCTOR));
        String roleless = newLink(doctor);
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());
        refused(roleless);
        assertThat(jdbc.queryForObject("SELECT sum(credential_version) FROM app_user WHERE id IN (?, ?)", Integer.class,
                nurse.userId(), doctor.userId())).isZero();
    }

    @Test
    void anExpiredLink_isRefused() throws Exception {
        String token = newLink(nurse);
        jdbc.update("UPDATE password_reset_link SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                nurse.userId());
        refused(token);
        login(nurse, OLD).andExpect(status().isOk());
    }

    /** The lone administrator of a new clinic has nobody to ask for a link. */
    @Test
    void aPendingClinicsAdmin_canReset() throws Exception {
        long waiting = staff.verifiedClinic();
        Member owner = confirmed(staff.active(waiting, StaffType.ADMIN));
        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", waiting);
        use(newLink(owner), NEW).andExpect(status().isNoContent());
        login(owner, NEW).andExpect(status().isOk());
    }

    /** The same person at two clinics has two logins: a link changes one of them. */
    @Test
    void aLink_isForOneClinic() throws Exception {
        Member there = confirmed(staff.alsoIn(staff.verifiedClinic(), nurse, StaffType.NURSE));
        use(newLink(nurse), NEW).andExpect(status().isNoContent());
        login(nurse, NEW).andExpect(status().isOk());
        login(there, OLD).andExpect(status().isOk());
    }

    @Test
    void whenMailIsOff_theOptionsSaySo_andAskingDoesNothing() throws Exception {
        mockMvc.perform(get("/api/v1/auth/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.password_reset").value(true));
        mail.turnOff();
        mockMvc.perform(get("/api/v1/auth/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.password_reset").value(false));
        ask(clinic, staff.email(nurse)).andExpect(status().isAccepted());
        settle();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_link WHERE user_id = ?", Integer.class,
                nurse.userId())).isZero();
    }

    @Test
    void badBodies_are400() throws Exception {
        for (Map<String, Object> body : List.<Map<String, Object>>of(Map.of("facility_id", 1),
                Map.of("facility_id", 1, "email", "not an email"), Map.of("email", "a@b.test"),
                Map.of("facility_id", 1, "email", "a".repeat(250) + "@b.test"))) {
            post("/api/v1/auth/forgot-password", body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        use(newLink(nurse), "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        login(nurse, OLD).andExpect(status().isOk());
    }

    private Member confirmed(Member member) {
        jdbc.update("UPDATE app_user SET email_confirmed_at = now() WHERE id = ?", member.userId());
        staff.password(member, OLD, encoder);
        return member;
    }

    /** Asks for a link, and returns the token in the email. */
    private String newLink(Member member) throws Exception {
        ask(member.facilityId(), staff.email(member)).andExpect(status().isAccepted());
        settle();
        var matcher = LINK.matcher(mail.to(staff.email(member)).getLast().text());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    /** Returns when every request handed over before it is done: both threads meet, so both were free. */
    private void settle() throws Exception {
        var bothFree = new CyclicBarrier(3);
        for (int i = 0; i < 2; i++) {
            mailExecutor.execute(() -> {
                try {
                    bothFree.await(20, TimeUnit.SECONDS);
                } catch (Exception late) {
                    throw new IllegalStateException(late);
                }
            });
        }
        bothFree.await(20, TimeUnit.SECONDS);
    }

    private void waitForRelease() {
        try {
            release.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private static Map<String, List<String>> headers(MockHttpServletResponse response) {
        Map<String, List<String>> all = new LinkedHashMap<>();
        response.getHeaderNames().forEach(name -> all.put(name, response.getHeaders(name)));
        return all;
    }

    private ResultActions ask(long facilityId, String email) throws Exception {
        return post("/api/v1/auth/forgot-password", Map.of("facility_id", facilityId, "email", email));
    }

    private ResultActions use(String token, String password) throws Exception {
        return post("/api/v1/auth/reset-password", Map.of("token", token, "password", password));
    }

    /** Every refusal reads the same. */
    private void refused(String token) throws Exception {
        var answer = use(token, "Another-Pass-3").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RESET_LINK_INVALID")).andReturn().getResponse();
        ObjectNode body = (ObjectNode) mapper.readTree(answer.getContentAsString());
        assertThat(body.get("message").asText()).isEqualTo("This link is invalid or has expired");
    }

    private ResultActions login(Member member, String password) throws Exception {
        return post("/api/v1/auth/login", Map.of("email", staff.email(member), "password", password,
                "facility_id", member.facilityId()));
    }

    private ResultActions post(String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }
}
