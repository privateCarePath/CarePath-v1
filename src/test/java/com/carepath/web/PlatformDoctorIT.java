package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** LIC-9 to 14: the operator reads, verifies, rejects and withdraws doctors' licences. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PlatformDoctorIT extends IntegrationTest {

    private static final String DOCTORS = "/api/v1/platform/doctors";
    private static final String BOTH = "{\"checks\":[\"REGISTER\",\"CARD\"]}";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;

    private StaffFixtures staff;
    private RequestPostProcessor operator;
    private long operatorId;
    private long clinic;
    private Member doctor;

    @BeforeEach
    void setUp() {
        PlatformFixtures.clearFacilities(jdbc);
        staff = new StaffFixtures(jdbc);
        operatorId = PlatformFixtures.seededAdminId(jdbc);
        operator = platformAdmin(operatorId);
        clinic = PlatformFixtures.completeFacility(jdbc, "VERIFIED");
        doctor = named("Hana Adel", staff.uncheckedDoctor(clinic));
    }

    // --- the lists -----------------------------------------------------------------------------

    @Test
    void waiting_isOldestFirst_andTheOthersNewestFirst() throws Exception {
        for (String state : List.of("PENDING", "VERIFIED", "REJECTED", "WITHDRAWN")) {
            long older = sentAgo(staff.uncheckedDoctor(clinic), state, "204417", 60);
            long newer = sentAgo(staff.uncheckedDoctor(clinic), state, "204418", 30);
            assertThat(ids(list(state))).as(state)
                    .isEqualTo("PENDING".equals(state) ? List.of(older, newer) : List.of(newer, older));
        }
        assertThat(ids(json(call(get(DOCTORS))))).as("waiting, unless asked otherwise").isEqualTo(ids(list("PENDING")));
    }

    @Test
    void aRow_saysWhoAndWhere() throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        JsonNode page = json(call(get(DOCTORS)).andExpect(header().string("Cache-Control", "no-store")));

        JsonNode row = page.get("items").get(0);
        assertThat(fields(row)).containsExactlyInAnyOrder("id", "full_name", "clinic_id", "clinic_name", "specialty",
                "syndicate", "number", "sent_at");
        assertThat(row.get("id").asLong()).isEqualTo(id);
        assertThat(row.get("full_name").asString()).isEqualTo("Hana Adel");
        assertThat(row.get("clinic_name").asString()).isEqualTo("Fixture clinic");
        assertThat(row.get("specialty").asString()).isEqualTo("General Practice");
        assertThat(row.get("syndicate").asString()).isEqualTo("DOCTORS");
        assertThat(row.get("number").asString()).isEqualTo("204417");
        assertThat(page.get("waiting").asLong()).isEqualTo(1);
        assertThat(page.has("next_cursor")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "VERIFIED"})
    void fiftyAtATime_eachOnce_alsoWhenSentTogether(String state) throws Exception {
        List<Long> all = IntStream.range(0, 53)
                .mapToObj(i -> staff.licence(staff.uncheckedDoctor(clinic), state, "20441" + i)).toList();
        jdbc.update("UPDATE doctor_licence SET submitted_at = '2026-12-25T10:00:00.123456Z'");

        JsonNode first = list(state);
        assertThat(first.get("items")).hasSize(50);
        JsonNode second = json(call(get(DOCTORS).param("status", state).param("cursor", first.get("next_cursor").asString())));
        assertThat(second.has("next_cursor")).isFalse();
        List<Long> read = new ArrayList<>(ids(first));
        read.addAll(ids(second));
        assertThat(read).isEqualTo("PENDING".equals(state) ? all : all.reversed());
        assertThat(second.get("waiting").asLong()).isEqualTo("PENDING".equals(state) ? 53 : 0);
        call(get(DOCTORS).param("cursor", "nonsense")).andExpect(status().isBadRequest());
    }

    /** Review Focus 4. */
    @Test
    void aLoginSentAgainAfterARejection_isOnlyInWaiting() throws Exception {
        staff.licence(doctor, "WITHDRAWN", "204416");
        staff.licence(doctor, "REJECTED", "204417");
        assertThat(ids(list("WITHDRAWN"))).as("only their latest").isEmpty();
        assertThat(ids(list("REJECTED"))).hasSize(1);

        long again = staff.licence(doctor, "PENDING", "204418");
        assertThat(ids(list("REJECTED"))).isEmpty();
        assertThat(ids(list("PENDING"))).containsExactly(again);
    }

    @Test
    void onlyDoctorsWhoWorkAtAnOpenClinic_areListed() throws Exception {
        long inReview = PlatformFixtures.completeFacility(jdbc, "PENDING");
        long listed = staff.licence(staff.uncheckedDoctor(inReview), "PENDING", "204417");
        for (String closed : List.of("REJECTED", "SUSPENDED")) {
            staff.licence(staff.uncheckedDoctor(PlatformFixtures.facility(jdbc, closed)), "PENDING", "204417");
        }
        staff.licence(doctor, "PENDING", "204417");
        leaves(doctor);
        staff.licence(staff.pending(clinic, StaffType.DOCTOR), "PENDING", "204417");

        JsonNode page = list("PENDING");
        assertThat(ids(page)).containsExactly(listed);
        assertThat(page.get("waiting").asLong()).isEqualTo(1);
    }

    // --- one doctor ----------------------------------------------------------------------------

    @Test
    void thePage_showsTheRequestTheClinicAndTheHistory() throws Exception {
        long rejected = sentAgo(doctor, "PENDING", "204416", 90);
        reason(rejected, "reject", "Not in the register").andExpect(status().isOk());
        long id = sentAgo(doctor, "PENDING", "204417", 0);

        JsonNode page = json(call(get(DOCTORS + "/" + id)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));

        assertThat(fields(page)).containsExactlyInAnyOrder("id", "state", "full_name", "email", "specialty", "clinic",
                "syndicate", "number", "sent_at", "same_number", "history");
        assertThat(page.get("state").asString()).isEqualTo("PENDING");
        assertThat(page.get("email").asString()).isEqualTo(staff.email(doctor));
        assertThat(page.at("/clinic/name").asString()).isEqualTo("Fixture clinic");
        assertThat(page.at("/clinic/phone").asString()).isEqualTo("0862345561");
        assertThat(page.at("/clinic/status").asString()).isEqualTo("VERIFIED");
        assertThat(page.get("same_number")).isEmpty();
        assertThat(page.get("history").findValuesAsString("action")).containsExactlyInAnyOrder("SENT", "DOCTOR_REJECT", "SENT");
        assertThat(page.get("history").get(2).get("number").asString()).isEqualTo("204416");
        JsonNode decision = page.get("history").get(page.at("/history/0/action").asString().equals("SENT") ? 1 : 0);
        assertThat(decision.get("reason").asString()).isEqualTo("Not in the register");
        assertThat(decision.get("number").asString()).isEqualTo("204416");
        assertThat(fields(decision)).containsExactlyInAnyOrder("action", "at", "syndicate", "number", "reason");
    }

    /** LIC-11. */
    @Test
    void theSameNumberElsewhere_isShown() throws Exception {
        long other = PlatformFixtures.completeFacility(jdbc, "PENDING");
        Member twin = named("H. Adel", staff.uncheckedDoctor(other));
        staff.licence(twin, "REPLACED", "204417");
        long twins = staff.licence(twin, "VERIFIED", "٢٠٤-٤١٧");
        Member dentist = staff.uncheckedDoctor(clinic);
        jdbc.update("UPDATE doctor_licence SET syndicate = 'DENTISTS' WHERE id = ?", staff.licence(dentist, "PENDING", "204417"));
        staff.licence(doctor, "REJECTED", "204417");
        long id = staff.licence(doctor, "PENDING", "204 417");

        JsonNode same = json(call(get(DOCTORS + "/" + id))).get("same_number");
        assertThat(same).hasSize(1);
        assertThat(fields(same.get(0))).containsExactlyInAnyOrder("id", "full_name", "clinic_name", "status");
        assertThat(same.get(0).get("id").asLong()).isEqualTo(twins);
        assertThat(same.get(0).get("full_name").asString()).isEqualTo("H. Adel");
        assertThat(same.get(0).get("status").asString()).isEqualTo("VERIFIED");
    }

    @Test
    void anUnknownRequest_is404() throws Exception {
        notFound(call(get(DOCTORS + "/987654321")));
        notFound(call(post(DOCTORS + "/987654321/verify").contentType(MediaType.APPLICATION_JSON).content(BOTH)));
        notFound(reason(987654321, "reject", "x"));
        notFound(reason(987654321, "withdraw", "x"));
    }

    // --- decisions -----------------------------------------------------------------------------

    /** LIC-10. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"checks\":[]}", "{\"checks\":[\"REGISTER\"]}", "{\"checks\":[\"CARD\",\"CARD\"]}",
            "{\"checks\":[\"REGISTER\",null]}"})
    void verify_needsBothChecks(String body) throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        call(post(DOCTORS + "/" + id + "/verify").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("LICENCE_CHECKS_REQUIRED"));
        assertThat(state(id)).isEqualTo("PENDING");
        assertThat(audit(id)).isEmpty();
    }

    @Test
    void anUnknownCheck_is400() throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        call(post(DOCTORS + "/" + id + "/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"checks\":[\"REGISTER\",\"CARD\",\"FACE\"]}")).andExpect(status().isBadRequest());
        assertThat(state(id)).isEqualTo("PENDING");
    }

    /** LIC-13. */
    @Test
    void verify_isRecorded_andTheDoctorSeesIt(CapturedOutput output) throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        verify(id).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.state").value("VERIFIED")).andExpect(jsonPath("$.decided_at").exists())
                .andExpect(jsonPath("$.history[0].action").value("DOCTOR_VERIFY"));

        assertThat(audit(id)).containsExactly(Map.of("action", "DOCTOR_VERIFY", "platform_admin_id", operatorId,
                "facility_id", clinic, "reason", "checks:REGISTER,CARD"));
        mockMvc.perform(get("/api/v1/me/licence").with(doctor.auth())).andExpect(jsonPath("$.status").value("VERIFIED"));
        assertThat(output.getAll()).doesNotContain("204417", "Hana Adel");
    }

    @ParameterizedTest
    @CsvSource({"PENDING, reject, REJECTED, DOCTOR_REJECT", "VERIFIED, withdraw, WITHDRAWN, DOCTOR_WITHDRAW"})
    void aRefusal_needsAReason_andTheDoctorReadsIt(String from, String action, String to, String audited) throws Exception {
        long id = staff.licence(doctor, from, "204417");
        for (String empty : List.of("", "  ", "x".repeat(501))) {
            reason(id, action, empty).andExpect(status().isBadRequest());
        }
        reason(id, action, null).andExpect(status().isBadRequest());
        assertThat(state(id)).isEqualTo(from);

        reason(id, action, " The card is not theirs ").andExpect(status().isOk()).andExpect(jsonPath("$.state").value(to));
        assertThat(audit(id)).containsExactly(Map.of("action", audited, "platform_admin_id", operatorId,
                "facility_id", clinic, "reason", "The card is not theirs"));
        mockMvc.perform(get("/api/v1/me/licence").with(doctor.auth())).andExpect(jsonPath("$.status").value(to))
                .andExpect(jsonPath("$.reason").value("The card is not theirs"));
    }

    /** LIC-9: each decision from one state only. */
    @ParameterizedTest
    @CsvSource({"VERIFIED, verify", "REJECTED, verify", "WITHDRAWN, verify", "REPLACED, verify", "VERIFIED, reject",
            "REJECTED, reject", "WITHDRAWN, reject", "REPLACED, reject", "PENDING, withdraw", "REJECTED, withdraw",
            "WITHDRAWN, withdraw", "REPLACED, withdraw"})
    void aRequestThatMovedOn_isNotDecided(String from, String action) throws Exception {
        long id = staff.licence(doctor, from, "204417");
        ("verify".equals(action) ? verify(id) : reason(id, action, "x")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LICENCE_CHANGED"));
        assertThat(state(id)).isEqualTo(from);
        assertThat(audit(id)).isEmpty();
    }

    @Test
    void twoOperatorsAtOnce_oneDecides() throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        assertThat(atOnce(() -> statusOf(verify(id)), () -> statusOf(reason(id, "reject", "x"))))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(audit(id)).hasSize(1);
    }

    /** Review Focus 1: whoever comes first, the operator never verifies a number they didn't see. */
    @Test
    void aNumberChangedDuringTheDecision_isNeverVerified() throws Exception {
        for (int i = 0; i < 12; i++) {
            Member member = staff.uncheckedDoctor(clinic);
            long id = staff.licence(member, "PENDING", "204417");
            List<Integer> answers = atOnce(() -> statusOf(verify(id)),
                    () -> statusOf(mockMvc.perform(put("/api/v1/me/licence").with(member.auth())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"syndicate\":\"DOCTORS\",\"number\":\"204418\"}"))));
            assertThat(answers).containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForList("SELECT number || ' ' || state FROM doctor_licence WHERE app_user_id = ? "
                    + "ORDER BY id", String.class, member.userId())).isEqualTo(answers.getFirst() == 200
                            ? List.of("204417 VERIFIED") : List.of("204417 REPLACED", "204418 PENDING"));
        }
    }

    /** LIC-14. */
    @Test
    void someoneWhoLeft_canStillBeWithdrawnByAddress() throws Exception {
        long id = staff.licence(doctor, "VERIFIED", "204417");
        leaves(doctor);
        call(get(DOCTORS + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.specialty").value("General Practice"));
        reason(id, "withdraw", "Struck off").andExpect(status().isOk());
        assertThat(state(id)).isEqualTo("WITHDRAWN");
    }

    @Test
    void aClinicsHistory_leavesTheseDecisionsOut() throws Exception {
        verify(staff.licence(doctor, "PENDING", "204417")).andExpect(status().isOk());
        call(get("/api/v1/platform/facilities/" + clinic)).andExpect(status().isOk())
                .andExpect(jsonPath("$.history").isEmpty());
    }

    @ParameterizedTest
    @EnumSource(StaffType.class)
    void staff_areRefused(StaffType type) throws Exception {
        long id = staff.licence(doctor, "PENDING", "204417");
        RequestPostProcessor member = staff.active(clinic, type).auth();
        mockMvc.perform(get(DOCTORS).with(member)).andExpect(status().isForbidden());
        mockMvc.perform(get(DOCTORS + "/" + id).with(member)).andExpect(status().isForbidden());
        mockMvc.perform(post(DOCTORS + "/" + id + "/verify").with(member).contentType(MediaType.APPLICATION_JSON)
                .content(BOTH)).andExpect(status().isForbidden());
        assertThat(state(id)).isEqualTo("PENDING");
        mockMvc.perform(get(DOCTORS)).andExpect(status().isUnauthorized());
    }

    // --- helpers -------------------------------------------------------------------------------

    private Member named(String name, Member member) {
        jdbc.update("UPDATE app_user SET full_name = ? WHERE id = ?", name, member.userId());
        return member;
    }

    private void leaves(Member member) {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", member.grantId());
    }

    private long sentAgo(Member member, String state, String number, int minutes) {
        long id = staff.licence(member, state, number);
        jdbc.update("UPDATE doctor_licence SET submitted_at = now() - make_interval(mins => ?) WHERE id = ?", minutes, id);
        return id;
    }

    private ResultActions call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request.with(operator));
    }

    private JsonNode list(String status) throws Exception {
        return json(call(get(DOCTORS).param("status", status)).andExpect(status().isOk()));
    }

    private ResultActions verify(long id) throws Exception {
        return call(post(DOCTORS + "/" + id + "/verify").contentType(MediaType.APPLICATION_JSON).content(BOTH));
    }

    private ResultActions reason(long id, String action, String reason) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("reason", reason);
        return call(post(DOCTORS + "/" + id + "/" + action).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private static void notFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LICENCE_NOT_FOUND"));
    }

    private static int statusOf(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private static List<Integer> atOnce(Callable<Integer> one, Callable<Integer> two) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await();
                return one.call();
            });
            var second = pool.submit(() -> {
                start.await();
                return two.call();
            });
            start.countDown();
            return List.of(first.get(), second.get());
        }
    }

    private String state(long id) {
        return jdbc.queryForObject("SELECT state FROM doctor_licence WHERE id = ?", String.class, id);
    }

    private List<Map<String, Object>> audit(long id) {
        return jdbc.queryForList("SELECT action, platform_admin_id, facility_id, reason FROM platform_admin_audit_log "
                + "WHERE doctor_licence_id = ?", id);
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
        return ids;
    }

    private static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
