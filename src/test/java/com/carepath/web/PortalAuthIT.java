package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.Cookie;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.portal.PatientSessionService;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.Tokens;
import com.carepath.service.DomainException;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** The patient realm: setup from a doctor's link, sign-in, refresh and sign-out (POR-4 to POR-7). */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PortalAuthIT extends IntegrationTest {

    private static final String PASSWORD = "Patient-Pass-42";
    private static final String OTHER_PASSWORD = "Patient-Pass-43";
    private static final String COOKIE = "carepath_portal_refresh";
    private static final String AUTH = "/api/v1/portal/auth/";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ArabicNameNormalizer names;
    @Autowired
    NationalIdHasher hasher;
    @Autowired
    PatientSessionService sessions;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private Member deskA;
    private Member deskB;
    private String card;
    private String email;
    private long atA;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        deskA = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        deskB = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        card = PatientFixtures.nationalId(1980);
        email = PortalFixtures.email();
        atA = patients.register(deskA.auth(), card, "Mona Ali", "01001234567");
    }

    // ---- setup -------------------------------------------------------

    @Test
    void setup_setsThePassword_signsIn_andUsesTheLinkUp() throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        MvcResult done = setup(link, email.toUpperCase(), PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.expires_in").value(900))
                .andReturn();
        String header = done.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).startsWith(COOKIE + "=").contains("HttpOnly").contains("Secure")
                .contains("SameSite=Strict").contains("Path=/api/v1/portal/auth");
        assertThat(maxAge(header)).isBetween(14 * 86400L, 14 * 86400L + 900);
        assertThat(done.getResponse().getContentAsString()).doesNotContain(cookie(done).getValue());
        assertThat(jdbc.queryForMap("SELECT status, email FROM patient_account WHERE person_id = ?", portal.personOf(atA)))
                .containsEntry("status", "ACTIVE").containsEntry("email", email);

        setup(link, email, OTHER_PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
        login(email, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void setup_withAnExpiredOrSupersededOrUnknownLink_is400() throws Exception {
        String first = portal.setupToken(deskA, atA, card);
        String second = portal.setupToken(deskA, atA, card);
        setup(first, email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
        jdbc.update("UPDATE patient_setup_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                Tokens.sha256Hex(second));
        setup(second, email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
        setup("no-such-token", email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
    }

    @Test
    void setup_withTheSameLinkTwiceAtOnce_setsOnePassword() throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        List<Integer> statuses = atOnce(
                () -> setup(link, email, PASSWORD).andReturn().getResponse().getStatus(),
                () -> setup(link, email, OTHER_PASSWORD).andReturn().getResponse().getStatus());
        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        boolean firstWon = statuses.get(0) == 200;
        login(email, firstWon ? PASSWORD : OTHER_PASSWORD).andExpect(status().isOk());
        login(email, firstWon ? OTHER_PASSWORD : PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void setup_withATakenEmailInAnotherCase_is409_andTheLinkStillWorks() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        String otherCard = PatientFixtures.nationalId(1981);
        long other = patients.register(deskA.auth(), otherCard, "Huda Said", "01001234568");
        String link = portal.setupToken(deskA, other, otherCard);

        setup(link, email.toUpperCase(), PASSWORD)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PORTAL_EMAIL_TAKEN"));
        setup(link, PortalFixtures.email(), PASSWORD).andExpect(status().isOk());
        // A dead link says nothing about who has an account.
        setup(link, email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
    }

    @Test
    void setup_ofTwoAccountsWithOneEmailAtOnce_givesItToOne() throws Exception {
        String otherCard = PatientFixtures.nationalId(1981);
        long other = patients.register(deskA.auth(), otherCard, "Huda Said", "01001234568");
        String one = portal.setupToken(deskA, atA, card);
        String two = portal.setupToken(deskA, other, otherCard);
        List<Integer> statuses = atOnce(
                () -> setup(one, email, PASSWORD).andReturn().getResponse().getStatus(),
                () -> setup(two, email, PASSWORD).andReturn().getResponse().getStatus());
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        setup(statuses.get(0) == 409 ? one : two, PortalFixtures.email(), PASSWORD).andExpect(status().isOk());
    }

    @Test
    void setup_again_changesThePassword_andEndsOldSessions() throws Exception {
        Cookie old = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        Cookie fresh = cookie(finishSetup(deskA, atA, card, email, OTHER_PASSWORD));

        login(email, PASSWORD).andExpect(status().isUnauthorized());
        login(email, OTHER_PASSWORD).andExpect(status().isOk());
        refresh(old).andExpect(status().isUnauthorized());
        // Coming back with the ended session is not a replay: the new one goes on.
        refresh(fresh).andExpect(status().isOk());
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
    }

    @Test
    void setup_linksTheIssuingClinic() throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        assertThat(portal.activeLinks(atA)).isZero();
        setup(link, email, PASSWORD).andExpect(status().isOk());
        assertThat(jdbc.queryForMap("SELECT l.facility_id, r.staff_type, r.clinic_id FROM patient_account_link l "
                + "JOIN staff_role r ON r.id = l.linked_by_staff_role_id "
                + "WHERE l.patient_id = ? AND l.unlinked_at IS NULL", atA))
                .containsEntry("facility_id", deskA.facilityId())
                .containsEntry("clinic_id", deskA.facilityId()).containsEntry("staff_type", "DOCTOR");
        portal.status(deskA, atA).andExpect(jsonPath("$.access").value("LINKED"))
                .andExpect(jsonPath("$.setup_link_expires_at").doesNotExist());
    }

    /** The amendment's rule: a desk must never open another clinic's visits. */
    @Test
    void setup_fromAnotherClinicsLink_unlinksTheFirstClinic() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        long atB = patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
        String link = portal.setupToken(deskB, atB, card);
        assertThat(portal.activeLinks(atA)).isEqualTo(1);

        setup(link, PortalFixtures.email(), OTHER_PASSWORD).andExpect(status().isOk());

        assertThat(portal.activeLinks(atB)).isEqualTo(1);
        var ended = jdbc.queryForMap("SELECT * FROM patient_account_link WHERE patient_id = ?", atA);
        assertThat(ended.get("unlinked_at")).isNotNull();
        assertThat(ended.get("unlinked_by_staff_role_id")).isNull();
        assertThat(ended.get("unlink_reason")).isEqualTo("new setup link from another clinic");
    }

    // ---- signing in from a doctor's link, to add the clinic --------------

    @Test
    void link_addsTheClinic_keepsTheOthers_andUsesTheLinkUp() throws Exception {
        MvcResult first = finishSetup(deskA, atA, card, email, PASSWORD);
        String before = mapper.readTree(first.getResponse().getContentAsString()).path("token").asText();
        long atB = atB();
        String link = portal.setupToken(deskB, atB, card);

        MvcResult done = signInFrom(link, email.toUpperCase(), PASSWORD)
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty()).andReturn();

        assertThat(portal.activeLinks(atA)).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT l.facility_id, r.staff_type, r.clinic_id FROM patient_account_link l "
                + "JOIN staff_role r ON r.id = l.linked_by_staff_role_id "
                + "WHERE l.patient_id = ? AND l.unlinked_at IS NULL", atB))
                .containsEntry("facility_id", deskB.facilityId())
                .containsEntry("clinic_id", deskB.facilityId()).containsEntry("staff_type", "DOCTOR");
        assertThat(maxAge(done.getResponse().getHeader(HttpHeaders.SET_COOKIE))).isPositive();
        me(before).andExpect(status().isOk()).andExpect(jsonPath("$.clinics.length()").value(2));
        refresh(cookie(first)).andExpect(status().isOk());

        signInFrom(link, email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
        setup(link, email, OTHER_PASSWORD).andExpect(status().isBadRequest());
    }

    /**
     * The hole this closes: a dishonest desk sets the account up with an email that looks like
     * the patient's. The honest clinic's link then never reaches that account, and the patient's
     * own setup ends it.
     */
    @Test
    void link_neverOpensTheClinicToAnAccountSomeoneElseSetUp() throws Exception {
        String lookAlike = PortalFixtures.email();
        String impostor = token(setup(portal.setupToken(deskA, atA, card), lookAlike, OTHER_PASSWORD));
        long atB = atB();
        String link = portal.setupToken(deskB, atB, card);

        signInFrom(link, email, PASSWORD)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        assertThat(portal.activeLinks(atB)).isZero();

        String patient = token(setup(link, email, PASSWORD));
        me(impostor).andExpect(status().isUnauthorized());
        login(lookAlike, OTHER_PASSWORD).andExpect(status().isUnauthorized());
        me(patient).andExpect(jsonPath("$.clinics.length()").value(1))
                .andExpect(jsonPath("$.clinics[0].id").value(deskB.facilityId()));
    }

    /** All refused alike, and the link still works afterwards. */
    @Test
    void link_withAnythingButThisAccountsOwnSignIn_is401_andLinksNothing() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        String otherCard = PatientFixtures.nationalId(1981);
        String otherEmail = PortalFixtures.email();
        long other = patients.register(deskA.auth(), otherCard, "Huda Said", "01001234568");
        finishSetup(deskA, other, otherCard, otherEmail, PASSWORD);
        long atB = atB();
        String link = portal.setupToken(deskB, atB, card);

        String wrong = refusal(signInFrom(link, email, "Wrong-Password-1"));
        assertThat(refusal(signInFrom(link, PortalFixtures.email(), PASSWORD))).isEqualTo(wrong);
        assertThat(refusal(signInFrom(link, otherEmail, PASSWORD))).as("someone else's account").isEqualTo(wrong);
        assertThat(portal.activeLinks(atB)).isZero();

        String third = PatientFixtures.nationalId(1982);
        long newcomer = patients.register(deskB.auth(), third, "Sara Adel", "01001234569");
        assertThat(refusal(signInFrom(portal.setupToken(deskB, newcomer, third), PortalFixtures.email(), PASSWORD)))
                .as("not set up yet").isEqualTo(wrong);

        signInFrom(link, email, PASSWORD).andExpect(status().isOk());
        assertThat(portal.activeLinks(atB)).isEqualTo(1);
    }

    @Test
    void link_withADeadLink_is400_evenWithTheRightPassword() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        long atB = atB();
        String superseded = portal.setupToken(deskB, atB, card);
        String expired = portal.setupToken(deskB, atB, card);
        jdbc.update("UPDATE patient_setup_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                Tokens.sha256Hex(expired));
        for (String dead : List.of(superseded, expired, "no-such-token")) {
            signInFrom(dead, email, PASSWORD)
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
        }
        assertThat(portal.activeLinks(atB)).isZero();
    }

    /** One count for both forms, or a link would double the guesses at a password. */
    @Test
    void link_failuresCountTowardTheSameLockoutAsSignIn() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        String link = portal.setupToken(deskB, atB(), card);
        int tries = 0;
        while (login(email, "Wrong-Password-1").andReturn().getResponse().getStatus() == 401 && tries++ < 20) {
            signInFrom(link, email, "Wrong-Password-1");
        }
        String locked = portal.json(login(email, PASSWORD)).path("code").asText();
        assertThat(locked).isEqualTo("ACCOUNT_LOCKED");
        assertThat(tries).as("sign-in alone would have allowed more").isLessThan(5);
        signInFrom(link, email, PASSWORD).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void link_twiceAtOnce_addsTheClinicOnce() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        long atB = atB();
        String link = portal.setupToken(deskB, atB, card);
        Callable<Integer> once = () -> signInFrom(link, email, PASSWORD).andReturn().getResponse().getStatus();
        assertThat(atOnce(once, once)).containsExactlyInAnyOrder(200, 400);
        assertThat(portal.activeLinks(atB)).isEqualTo(1);
    }

    @Test
    void link_forAClinicAlreadyLinked_keepsItsLink() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        signInFrom(portal.setupToken(deskA, atA, card), email, PASSWORD).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient_account_link WHERE patient_id = ?",
                Integer.class, atA)).isEqualTo(1);
        portal.status(deskA, atA).andExpect(jsonPath("$.access").value("LINKED"))
                .andExpect(jsonPath("$.setup_link_expires_at").doesNotExist());
    }

    @Test
    void setup_afterTheClinicRemovedAccess_is400() throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        portal.remove(staff.active(deskA.facilityId(), StaffType.ADMIN), atA, "Mistake").andExpect(status().isOk());
        setup(link, email, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PORTAL_SETUP_INVALID"));
    }

    @Test
    void setup_withABadBody_is400_andTheLinkStillWorks() throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        setup(link, "not-an-email", PASSWORD).andExpect(status().isBadRequest());
        setup(link, email, "short").andExpect(status().isBadRequest());
        // 72 characters, but more than the 72 bytes BCrypt reads.
        setup(link, email, "ك".repeat(72)).andExpect(status().isBadRequest());
        setup(link, email, PASSWORD).andExpect(status().isOk());
    }

    /** Otherwise whoever held the account a minute ago sees the clinic this setup just linked. */
    @Test
    void setup_again_refusesAccessTokensFromBefore_atOnce() throws Exception {
        String before = token(setup(portal.setupToken(deskA, atA, card), email, PASSWORD));
        me(before).andExpect(status().isOk());
        String after = token(setup(portal.setupToken(deskA, atA, card), email, "Another-Pass-43"));
        me(before).andExpect(status().isUnauthorized());
        me(after).andExpect(status().isOk());
    }

    @Test
    void setup_endsALockout_soAForgottenPasswordIsReallyFixed() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        for (int i = 0; i < 5; i++) {
            login(email, "Wrong-Password-1").andExpect(status().isUnauthorized());
        }
        assertThat(login(email, PASSWORD).andReturn().getResponse().getStatus()).as("locked").isNotEqualTo(200);
        finishSetup(deskA, atA, card, email, OTHER_PASSWORD);
        login(email, OTHER_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void nothingSecretIsLogged(CapturedOutput output) throws Exception {
        String link = portal.setupToken(deskA, atA, card);
        setup(link, "not-an-email", PASSWORD).andExpect(status().isBadRequest());
        Cookie cookie = cookie(setup(link, email, PASSWORD).andExpect(status().isOk()).andReturn());
        login(email, "Wrong-Password-1").andExpect(status().isUnauthorized());
        String again = portal.setupToken(deskA, atA, card);
        signInFrom(again, email, PASSWORD).andExpect(status().isOk());
        assertThat(output.getAll()).doesNotContain(again);
        assertThat(output.getAll()).doesNotContain(link).doesNotContain(PASSWORD).doesNotContain(cookie.getValue())
                .doesNotContain("Wrong-Password-1").doesNotContain(card);
    }

    // ---- sign-in, refresh, sign-out ------------------------------------

    @Test
    void login_afterSetup_works() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        login(email.toUpperCase(), PASSWORD)
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.expires_in").value(900));
    }

    @Test
    void login_beforeSetup_is401() throws Exception {
        portal.setupToken(deskA, atA, card);
        login(email, PASSWORD)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    /** A sign-in that checked the old password just before a new setup finished gets no session. */
    @Test
    void aSessionIsNotOpened_onAPasswordThatHasSinceChanged() throws Exception {
        finishSetup(deskA, atA, card, email, PASSWORD);
        var account = jdbc.queryForMap("SELECT id, password_hash FROM patient_account WHERE email = ?", email);
        finishSetup(deskA, atA, card, email, OTHER_PASSWORD);
        assertThatThrownBy(() -> sessions.open((Long) account.get("id"), (String) account.get("password_hash")))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void refresh_rotates_andAReplayEndsTheSession() throws Exception {
        Cookie first = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        MvcResult refreshed = refresh(first).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty()).andReturn();
        Cookie second = cookie(refreshed);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        MvcResult replay = refresh(first).andExpect(status().isUnauthorized()).andReturn();
        assertThat(maxAge(replay.getResponse().getHeader(HttpHeaders.SET_COOKIE))).isZero();
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void refresh_ofOneTokenTwiceAtOnce_isAReplay() throws Exception {
        Cookie cookie = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        assertThat(atOnce(
                () -> refresh(cookie).andReturn().getResponse().getStatus(),
                () -> refresh(cookie).andReturn().getResponse().getStatus())).containsExactlyInAnyOrder(200, 401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient_refresh_token t JOIN patient_account a "
                + "ON a.id = t.patient_account_id WHERE a.email = ? AND t.used_at IS NULL AND t.revoked_at IS NULL",
                Integer.class, email)).isZero();
    }

    @Test
    void refresh_neverReachesPastThirtyDaysFromSignIn() throws Exception {
        Cookie cookie = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        jdbc.update("UPDATE patient_refresh_token SET session_started_at = now() - interval '29 days 23 hours' "
                + "WHERE token_hash = ?", Tokens.sha256Hex(cookie.getValue()));
        MvcResult refreshed = refresh(cookie).andExpect(status().isOk()).andReturn();
        assertThat(maxAge(refreshed.getResponse().getHeader(HttpHeaders.SET_COOKIE))).isBetween(1L, 3600L);
    }

    @Test
    void refresh_withoutACookie_orWithAnExpiredOne_is401() throws Exception {
        mockMvc.perform(post(AUTH + "refresh")).andExpect(status().isUnauthorized());
        Cookie cookie = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        jdbc.update("UPDATE patient_refresh_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                Tokens.sha256Hex(cookie.getValue()));
        refresh(cookie).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_endsTheSession() throws Exception {
        Cookie cookie = cookie(finishSetup(deskA, atA, card, email, PASSWORD));
        MvcResult out = mockMvc.perform(post(AUTH + "logout").cookie(cookie)).andExpect(status().isOk()).andReturn();
        assertThat(maxAge(out.getResponse().getHeader(HttpHeaders.SET_COOKIE))).isZero();
        refresh(cookie).andExpect(status().isUnauthorized());
        mockMvc.perform(post(AUTH + "logout")).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------

    /** Gives a link at this desk and finishes setup with it. */
    private MvcResult finishSetup(Member desk, long patient, String nationalId, String mail, String password)
            throws Exception {
        return setup(portal.setupToken(desk, patient, nationalId), mail, password)
                .andExpect(status().isOk()).andReturn();
    }

    private ResultActions setup(String token, String mail, String password) throws Exception {
        return send("setup", Map.of("token", token, "email", mail, "password", password));
    }

    private String token(ResultActions result) throws Exception {
        return portal.json(result.andExpect(status().isOk())).path("token").asText();
    }

    private ResultActions me(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + token));
    }

    /** Signs in to an existing account from a doctor's link, which adds that doctor's clinic. */
    private ResultActions signInFrom(String link, String mail, String password) throws Exception {
        return send("link", Map.of("token", link, "email", mail, "password", password));
    }

    private long atB() throws Exception {
        return patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
    }

    /** The whole body of a 401, less what differs on every request. */
    private String refusal(ResultActions result) throws Exception {
        ObjectNode body = (ObjectNode) portal.json(result.andExpect(status().isUnauthorized()));
        return body.without(List.of("timestamp", "request_id", "correlation_id")).toString();
    }

    private ResultActions login(String mail, String password) throws Exception {
        return send("login", Map.of("email", mail, "password", password));
    }

    private ResultActions send(String route, Map<String, String> body) throws Exception {
        return mockMvc.perform(post(AUTH + route).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private ResultActions refresh(Cookie cookie) throws Exception {
        return mockMvc.perform(post(AUTH + "refresh").cookie(cookie));
    }

    private static Cookie cookie(MvcResult result) {
        return result.getResponse().getCookie(COOKIE);
    }

    private static long maxAge(String setCookie) {
        String value = setCookie.substring(setCookie.indexOf("Max-Age=") + 8);
        return Long.parseLong(value.contains(";") ? value.substring(0, value.indexOf(';')) : value);
    }

    private static List<Integer> atOnce(Callable<Integer> one, Callable<Integer> two) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> calls = new ArrayList<>();
            for (Callable<Integer> call : List.of(one, two)) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> call : calls) {
                statuses.add(call.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
