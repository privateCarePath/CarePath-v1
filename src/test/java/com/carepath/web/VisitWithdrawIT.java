package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** An administrator withdraws a reported visit, every version of it at once (REV-6, REV-7, REV-9). */
@AutoConfigureMockMvc
class VisitWithdrawIT extends IntegrationTest {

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
    JwtService jwt;

    private StaffFixtures staff;
    private PortalFixtures portal;
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member admin;
    private Member desk;
    private long patient;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        admin = staff.active(clinic, StaffType.ADMIN);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        jdbc.update("UPDATE app_user SET full_name = 'Dr Hany' WHERE id = ?", doctor.userId());
        jdbc.update("UPDATE app_user SET full_name = 'Nadia Admin' WHERE id = ?", admin.userId());
        patient = patients.register(desk.auth(), PatientFixtures.nationalId(1973), "Mona Ali", "01001234567");
        token = jwt.issuePatient(portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash"), 0);
    }

    @Test
    void withdrawing_voidsEveryStandingVersion_andAnswersEachReport() throws Exception {
        long original = reported("Flu");
        long middle = amend(original, "X-ray came back");
        dispute(token, middle, "ATTENDED_BUT_CONTENT_WRONG", null);
        long last = amend(middle, "Second X-ray");
        long otherVisit = reported("Cough");

        withdraw(admin, middle, " \n Wrong patient ").andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(voids()).extracting(v -> v.get("visit_id")).containsExactly(original, middle, last);
        assertThat(voids()).allSatisfy(v -> assertThat(v).containsEntry("reason", "Wrong patient")
                .containsEntry("voided_by", admin.userId()).containsEntry("facility_id", clinic));
        for (long version : List.of(original, middle)) {
            assertThat(answers(version)).containsExactly("CORRECTION", "WITHDRAWAL");
        }
        assertThat(jdbc.queryForList("SELECT DISTINCT body || '/' || responded_as || '/' || responding_staff_id "
                + "FROM visit_review_response WHERE kind = 'WITHDRAWAL' AND facility_id = ?", String.class, clinic))
                .containsExactly("Wrong patient/ADMIN/" + admin.userId());
        assertThat(answers(otherVisit)).isEmpty();
        visits.get(admin.auth(), "/api/v1/clinic/disputes/count").andExpect(jsonPath("$.unanswered").value(1));
    }

    @Test
    void aVersionVoidedBefore_keepsItsOwnReason() throws Exception {
        long original = reported("Flu");
        long correction = amend(original, "X-ray came back");
        voidIt(correction);

        withdraw(admin, original, "Wrong patient").andExpect(status().isNoContent());

        assertThat(voids()).extracting(v -> v.get("visit_id") + " " + v.get("reason"))
                .containsExactly(correction + " Typo", original + " Wrong patient");
    }

    /** REV-9: the patient reads that the visit is gone, and why, and nothing it said. */
    @Test
    void thePatient_readsTheWithdrawalAndNoClinicalText() throws Exception {
        long original = reported("Hypertension");
        amend(original, "X-ray came back");

        withdraw(admin, original, "Wrong patient").andExpect(status().isNoContent());

        String body = mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Hypertension", "Bronchitis", "X-ray came back");
        JsonNode list = mapper.readTree(body);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).path("withdrawn").asBoolean()).isTrue();
        assertThat(list.get(0).path("version_only").asBoolean(true)).isFalse();
        assertThat(list.get(0).path("review").path("answers")).extracting(a -> a.path("body").asText())
                .containsExactly("Wrong patient");
    }

    @Test
    void aReportThatIsNotThere_is404() throws Exception {
        long unreported = visits.record(doctor.auth(), patient, "Flu");
        long confirmed = visits.record(doctor.auth(), patient, "Cough");
        mockMvc.perform(post("/api/v1/portal/visits/" + confirmed + "/confirm")
                .header("Authorization", "Bearer " + token)).andExpect(status().isCreated());
        long reported = reported("Asthma");
        // Only the version that was reported has the report.
        long correction = amend(reported, "X-ray came back");
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.ADMIN);

        for (long visit : List.of(unreported, confirmed, correction, 999_999_999L)) {
            refused(withdraw(admin, visit, "Wrong patient"), 404, "DISPUTE_NOT_FOUND");
        }
        refused(withdraw(elsewhere, reported, "Wrong patient"), 404, "DISPUTE_NOT_FOUND");
        assertThat(voids()).isEmpty();
    }

    @Test
    void aReportedVersionAlreadyVoided_is409() throws Exception {
        long original = reported("Flu");
        long correction = amend(original, "X-ray came back");
        voidIt(original);

        refused(withdraw(admin, original, "Wrong patient"), 409, "VISIT_ALREADY_VOIDED");

        assertThat(voids()).extracting(v -> v.get("visit_id")).containsExactly(original).doesNotContain(correction);
        assertThat(answers(original)).containsExactly("CORRECTION", "WITHDRAWAL");
    }

    @Test
    void anAdminWhoIsThePatient_is409() throws Exception {
        long visit = reported("Flu");
        amend(visit, "X-ray came back");
        Member self = staff.active(clinic, StaffType.ADMIN);
        long person = portal.personOf(patient);
        jdbc.update("UPDATE app_user SET person_id = ? WHERE id = ?", person, self.userId());
        jdbc.update("UPDATE staff_role SET person_id = ? WHERE id = ?", person, self.grantId());

        refused(withdraw(new Member(clinic, person, self.userId(), self.grantId(), StaffType.ADMIN), visit,
                "I was not there"), 409, "OWN_REPORT");

        assertThat(voids()).isEmpty();
        assertThat(answers(visit)).containsExactly("CORRECTION");
        assertThat(portal.auditRows(patient, "VOID_VISIT")).isZero();
    }

    /** The owner's decision (2026-12-23): a clinic with one doctor may have nobody else to withdraw it. */
    @Test
    void anAdminWhoIsTheVisitsDoctor_canWithdraw() throws Exception {
        long visit = reported("Flu");
        long grant = staff.grant(doctor, StaffType.ADMIN, "ACTIVE");
        Member both = new Member(clinic, doctor.personId(), doctor.userId(), grant, StaffType.ADMIN);

        withdraw(both, visit, "Wrong patient").andExpect(status().isNoContent());

        assertThat(voids()).extracting(v -> v.get("visit_id") + " by " + v.get("voided_by"))
                .containsExactly(visit + " by " + doctor.userId());
        assertThat(answers(visit)).containsExactly("WITHDRAWAL");
    }

    /** Whitespace of any kind: the patient reads this as the clinic's answer. */
    @Test
    void aBlankOrLongReason_is400() throws Exception {
        long visit = reported("Flu");

        for (String reason : List.of("", "  \n", "\u2003\u2028", "x".repeat(1001))) {
            withdraw(admin, visit, reason).andExpect(status().isBadRequest());
        }
        visits.post(admin.auth(), path(visit), Map.of()).andExpect(status().isBadRequest());
        assertThat(voids()).isEmpty();

        withdraw(admin, visit, "x".repeat(1000)).andExpect(status().isNoContent());
    }

    @Test
    void onlyAnAdmin_canWithdraw() throws Exception {
        long visit = reported("Flu");

        for (Member member : List.of(doctor, desk, staff.active(clinic, StaffType.NURSE))) {
            withdraw(member, visit, "Wrong patient").andExpect(status().isForbidden());
        }
        assertThat(voids()).isEmpty();
    }

    /** REV-11: one row for the act, however many versions it voids. */
    @Test
    void withdrawing_writesOneAuditRow() throws Exception {
        long visit = reported("Flu");
        amend(visit, "X-ray came back");

        withdraw(admin, visit, "Wrong patient").andExpect(status().isNoContent());

        assertThat(jdbc.queryForList("SELECT facility_id, user_id, person_id FROM access_log WHERE patient_id = ? "
                + "AND action = 'VOID_VISIT'", patient)).containsExactly(
                Map.of("facility_id", clinic, "user_id", admin.userId(), "person_id", portal.personOf(patient)));
    }

    /** From the same report, and from two reports on two versions of the visit. */
    @Test
    void twoAtOnce_oneWins() throws Exception {
        Member second = staff.active(clinic, StaffType.ADMIN);
        for (int round = 0; round < 30; round++) {
            long original = visits.record(doctor.auth(), patient, "Round " + round);
            insertReport(original);
            long correction = amend(original, "X-ray came back");
            insertReport(correction);
            long other = round % 2 == 0 ? original : correction;
            int voidsBefore = voids().size();

            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Integer> statuses = new ArrayList<>();
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> race(start, admin, original)),
                        pool.submit(() -> race(start, second, other)));
                start.countDown();
                for (Future<Integer> call : calls) {
                    statuses.add(call.get(30, TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(204, 409);
            assertThat(voids()).as("round " + round).hasSize(voidsBefore + 2);
            assertThat(answers(original)).as("round " + round).containsExactly("CORRECTION", "WITHDRAWAL");
            assertThat(answers(correction)).as("round " + round).containsExactly("WITHDRAWAL");
        }
    }

    // ------------------------------------------------------------------

    private static String path(long visit) {
        return "/api/v1/visits/" + visit + "/dispute/withdraw";
    }

    private ResultActions withdraw(Member member, long visit, String reason) throws Exception {
        return visits.post(member.auth(), path(visit), Map.of("reason", reason));
    }

    private int race(CountDownLatch start, Member member, long visit) throws Exception {
        start.await();
        return withdraw(member, visit, "race").andReturn().getResponse().getStatus();
    }

    private void refused(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    /** A report written straight to the table: the portal limits how many a patient sends. */
    private void insertReport(long visit) {
        jdbc.update("""
                INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, created_by_account_id)
                SELECT v.facility_id, v.id, 'DISPUTED', 'I_DID_NOT_ATTEND', l.patient_account_id
                FROM visit v JOIN patient_account_link l ON l.patient_id = v.patient_id WHERE v.id = ?""", visit);
    }

    /** The clinic's voids, in the order they were written. */
    private List<Map<String, Object>> voids() {
        return jdbc.queryForList("SELECT facility_id, visit_id, voided_by, reason FROM voided_visit "
                + "WHERE facility_id = ? ORDER BY id", clinic);
    }

    /** The kinds of the answers to the report on this version, oldest first. */
    private List<String> answers(long visit) {
        return jdbc.queryForList("SELECT a.kind FROM visit_review_response a JOIN visit_review r "
                + "ON r.id = a.visit_review_id WHERE r.visit_id = ? ORDER BY a.id", String.class, visit);
    }

    /** A visit recorded by the doctor and reported by the patient. */
    private long reported(String diagnosis) throws Exception {
        long visit = visits.record(doctor.auth(), patient, diagnosis);
        dispute(token, visit, "I_DID_NOT_ATTEND", null);
        return visit;
    }

    private void dispute(String bearer, long visit, String reason, String detail) throws Exception {
        Map<String, Object> body = detail == null ? Map.of("reason", reason) : Map.of("reason", reason, "detail", detail);
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/dispute").header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
    }

    private long amend(long visit, String reason) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/visits/" + visit + "/amend",
                        Map.of("diagnosis", "Bronchitis", "amendment_reason", reason))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void voidIt(long visit) throws Exception {
        visits.post(admin.auth(), "/api/v1/visits/" + visit + "/void", Map.of("reason", "Typo"))
                .andExpect(status().isOk());
    }
}
