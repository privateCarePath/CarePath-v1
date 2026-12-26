package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

/** The administrator lists and counts the patients' reports (REV-5, REV-11, REV-12). */
@AutoConfigureMockMvc
class ClinicReportIT extends IntegrationTest {

    private static final String LIST = "/api/v1/clinic/disputes";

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
    private PatientFixtures patients;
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
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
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
    void theList_isNewestFirst_andShowsEachReport() throws Exception {
        long first = reported("Flu");
        long second = visits.record(doctor.auth(), patient, "Cough");
        dispute(token, second, "OTHER", "  That was my sister ");

        JsonNode page = list("");

        assertThat(page.fieldNames()).toIterable().containsExactly("items");
        assertThat(ids(page)).containsExactly(second, first);
        JsonNode newest = page.path("items").get(0);
        assertThat(newest.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "visit_id", "file_no",
                "visit_datetime", "doctor_name", "reason", "detail", "reported_at", "answered", "answers",
                "link_undone");
        assertThat(newest.path("file_no").asLong()).isEqualTo(
                jdbc.queryForObject("SELECT file_no FROM patient WHERE id = ?", Long.class, patient));
        assertThat(OffsetDateTime.parse(newest.path("visit_datetime").asText()).toInstant()).isEqualTo(
                jdbc.queryForObject("SELECT visit_datetime FROM visit WHERE id = ?", OffsetDateTime.class, second)
                        .toInstant());
        assertThat(newest.path("doctor_name").asText()).isEqualTo("Dr Hany");
        assertThat(newest.path("reason").asText()).isEqualTo("OTHER");
        assertThat(newest.path("detail").asText()).isEqualTo("That was my sister");
        assertThat(newest.path("reported_at").asText()).isNotBlank();
        assertThat(newest.path("answered").asBoolean(true)).isFalse();
        assertThat(newest.path("answers")).isEmpty();
    }

    @Test
    void theList_carriesNoClinicalText() throws Exception {
        long visit = portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits",
                Map.of("diagnosis", "Hypertension", "notes", "Avoid salt"))).path("id").asLong();
        dispute(token, visit, "I_DID_NOT_ATTEND", null);

        for (String query : List.of("", "?unanswered=false")) {
            String body = visits.get(admin.auth(), LIST + query).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).contains("I_DID_NOT_ATTEND").doesNotContain("Hypertension", "Avoid salt", "Mona Ali");
        }
    }

    @Test
    void unanswered_leavesOutAnAnsweredReport_andAllKeepsIt() throws Exception {
        long replied = reported("Flu");
        long corrected = reported("Cough");
        long waiting = reported("Asthma");
        reply(replied, "We are checking");
        amend(corrected, "X-ray came back");

        assertThat(ids(list(""))).containsExactly(waiting);
        assertThat(ids(list("?unanswered=true"))).containsExactly(waiting);
        assertThat(count()).isOne();

        JsonNode all = list("?unanswered=false");
        assertThat(ids(all)).containsExactly(waiting, corrected, replied);
        assertThat(all.path("items")).extracting(r -> r.path("answered").asBoolean())
                .containsExactly(false, true, true);
        JsonNode answer = all.path("items").get(2).path("answers").get(0);
        assertThat(answer.path("body").asText()).isEqualTo("We are checking");
        assertThat(answer.path("author_name").asText()).isEqualTo("Nadia Admin");
    }

    /** REV-5: the answer goes with the correction that wrote it. */
    @Test
    void aReportWhoseCorrectionWasVoided_isUnansweredAgain() throws Exception {
        long visit = reported("Flu");
        assertThat(count()).isOne();

        long correction = amend(visit, "X-ray came back");
        assertThat(count()).isZero();
        assertThat(ids(list(""))).isEmpty();

        voidIt(correction);
        assertThat(count()).isOne();
        assertThat(ids(list(""))).containsExactly(visit);
        assertThat(list("?unanswered=false").path("items").get(0).path("answered").asBoolean(true)).isFalse();
    }

    @Test
    void aWithdrawnReport_staysUnderAll_marked() throws Exception {
        long visit = reported("Flu");
        voidIt(visit);

        assertThat(ids(list(""))).isEmpty();
        assertThat(count()).isZero();
        JsonNode report = list("?unanswered=false").path("items").get(0);
        assertThat(report.path("visit_id").asLong()).isEqualTo(visit);
        assertThat(report.path("withdrawn_at").asText()).isNotBlank();
        assertThat(report.path("answers").get(0).path("kind").asText()).isEqualTo("WITHDRAWAL");
    }

    @Test
    void aReportedCorrection_carriesBothDates() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        long correction = amend(visit, "X-ray came back");
        dispute(token, correction, "ATTENDED_BUT_CONTENT_WRONG", null);

        JsonNode report = list("").path("items").get(0);

        assertThat(report.path("visit_id").asLong()).isEqualTo(correction);
        assertThat(OffsetDateTime.parse(report.path("corrected_at").asText()).toInstant()).isEqualTo(
                jdbc.queryForObject("SELECT created_at FROM visit WHERE id = ?", OffsetDateTime.class, correction)
                        .toInstant());
        assertThat(OffsetDateTime.parse(report.path("visit_datetime").asText()).toInstant()).isEqualTo(
                jdbc.queryForObject("SELECT visit_datetime FROM visit WHERE id = ?", OffsetDateTime.class, visit)
                        .toInstant());
    }

    @Test
    void pages_neitherRepeatNorSkip_whenAReportArrivesBetween() throws Exception {
        long oldest = reported("Flu");
        long middle = reported("Cough");
        long newest = reported("Asthma");

        for (String filter : List.of("unanswered=true", "unanswered=false")) {
            JsonNode first = list("?size=2&" + filter);
            assertThat(ids(first)).startsWith(newestReport()).hasSize(2);
            long shown = ids(first).get(1);
            reported("Late");

            JsonNode second = list("?size=2&" + filter + "&cursor=" + first.path("next_cursor").asText());

            List<Long> rest = new ArrayList<>(List.of(newest, middle, oldest));
            rest.removeIf(id -> id >= shown);
            assertThat(ids(second)).isEqualTo(rest);
            assertThat(second.has("next_cursor")).isFalse();
        }
    }

    /** Reports made in one transaction share their time, so the id breaks the tie. */
    @Test
    void reportsMadeAtTheSameInstant_areAllShownOnce() throws Exception {
        List<Long> made = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            made.add(visits.record(doctor.auth(), patient, "Flu"));
        }
        jdbc.update("""
                INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, created_by_account_id)
                SELECT v.facility_id, v.id, 'DISPUTED', 'I_DID_NOT_ATTEND', l.patient_account_id
                FROM visit v JOIN patient_account_link l ON l.patient_id = v.patient_id
                WHERE v.patient_id = ? ORDER BY v.id""", patient);

        JsonNode first = list("?size=2");
        JsonNode second = list("?size=2&cursor=" + first.path("next_cursor").asText());

        List<Long> seen = new ArrayList<>(ids(first));
        seen.addAll(ids(second));
        assertThat(seen).hasSize(3).containsExactlyInAnyOrderElementsOf(made);
    }

    @Test
    void aBadCursorOrSize_is400() throws Exception {
        for (String query : List.of("?cursor=zzz", "?size=0", "?size=101")) {
            visits.get(admin.auth(), LIST + query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
    }

    @Test
    void anotherClinicsReports_areNeitherListedNorCounted() throws Exception {
        reported("Flu");
        Member other = staff.active(staff.verifiedClinic(), StaffType.ADMIN);

        for (String query : List.of("", "?unanswered=false")) {
            assertThat(ids(portal.json(visits.get(other.auth(), LIST + query).andExpect(status().isOk())))).isEmpty();
        }
        visits.get(other.auth(), LIST + "/count").andExpect(jsonPath("$.unanswered").value(0));
        assertThat(count()).isOne();
    }

    @Test
    void onlyAnAdmin_canRead() throws Exception {
        reported("Flu");

        for (Member member : List.of(doctor, desk, staff.active(clinic, StaffType.NURSE))) {
            visits.get(member.auth(), LIST).andExpect(status().isForbidden());
            visits.get(member.auth(), LIST + "/count").andExpect(status().isForbidden());
        }
        assertThat(portal.auditRows(patient, "DISPUTE_LIST_VIEWED")).isZero();
    }

    /** REV-11: one row per patient shown, however many of their reports the page holds. */
    @Test
    void readingTheList_writesOneRowPerPatientShown() throws Exception {
        reported("Flu");
        reported("Cough");
        long other = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Omar Said", "01007654321");
        String othersToken = jwt.issuePatient(portal.activeAccount(doctor, other, PortalFixtures.email(), "hash"), 0);
        dispute(othersToken, visits.record(doctor.auth(), other, "Flu"), "I_DID_NOT_ATTEND", null);

        list("?size=1");
        assertThat(portal.auditRows(other, "DISPUTE_LIST_VIEWED")).isOne();
        assertThat(portal.auditRows(patient, "DISPUTE_LIST_VIEWED")).isZero();

        list("");
        assertThat(portal.auditRows(other, "DISPUTE_LIST_VIEWED")).isEqualTo(2);
        assertThat(portal.auditRows(patient, "DISPUTE_LIST_VIEWED")).isOne();
        assertThat(jdbc.queryForMap("SELECT facility_id, user_id, person_id FROM access_log WHERE patient_id = ? "
                + "AND action = 'DISPUTE_LIST_VIEWED'", patient)).containsEntry("facility_id", clinic)
                .containsEntry("user_id", admin.userId()).containsEntry("person_id", portal.personOf(patient));

        count();
        assertThat(portal.auditRows(patient, "DISPUTE_LIST_VIEWED")).isOne();
    }

    // ------------------------------------------------------------------

    private JsonNode list(String query) throws Exception {
        return portal.json(visits.get(admin.auth(), LIST + query).andExpect(status().isOk()));
    }

    private int count() throws Exception {
        JsonNode body = portal.json(visits.get(admin.auth(), LIST + "/count").andExpect(status().isOk()));
        assertThat(body.fieldNames()).toIterable().containsExactly("unanswered");
        return body.path("unanswered").asInt(-1);
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("visit_id").asLong()));
        return ids;
    }

    private long newestReport() {
        return jdbc.queryForObject("SELECT visit_id FROM visit_review WHERE facility_id = ? "
                + "ORDER BY created_at DESC, id DESC LIMIT 1", Long.class, clinic);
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

    private void reply(long visit, String body) throws Exception {
        visits.post(admin.auth(), "/api/v1/visits/" + visit + "/dispute/responses", Map.of("body", body))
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
