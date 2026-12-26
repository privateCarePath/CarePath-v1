package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;

/** The clinic answers a patient's report: by a reply, a correction or a void (REV-5, REV-6, REV-11). */
@AutoConfigureMockMvc
class VisitDisputeIT extends IntegrationTest {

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
    void aDoctorReplies_andThePatientReadsIt_withoutAName() throws Exception {
        long visit = reported("Flu");

        JsonNode answer = portal.json(reply(doctor, visit, " \n We are checking \t ").andExpect(status().isCreated()));

        assertThat(answer.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "kind", "body", "author_name", "created_at");
        assertThat(answer.path("id").asLong()).isPositive();
        assertThat(answer.path("kind").asText()).isEqualTo("REPLY");
        assertThat(answer.path("body").asText()).isEqualTo("We are checking");
        assertThat(answer.path("author_name").asText()).isEqualTo("Dr Hany");
        assertThat(answer.path("created_at").asText()).isNotBlank();
        assertThat(answers(visit)).containsExactly(row("DOCTOR", "REPLY", "We are checking", doctor));

        String read = patientReads();
        JsonNode shown = mapper.readTree(read).get(0).path("review").path("answers").get(0);
        assertThat(shown.path("body").asText()).isEqualTo("We are checking");
        assertThat(shown.fieldNames()).toIterable().containsExactlyInAnyOrder("kind", "body", "created_at");
    }

    @Test
    void anAdminReplies_andReadsNoClinicalText() throws Exception {
        long visit = reported("Hypertension");

        String body = reply(admin, visit, "We are checking").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(body).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "kind", "body", "author_name", "created_at");
        assertThat(mapper.readTree(body).path("author_name").asText()).isEqualTo("Nadia Admin");
        assertThat(body).doesNotContain("Hypertension");
        assertThat(answers(visit)).containsExactly(row("ADMIN", "REPLY", "We are checking", admin));
    }

    /** The doctor grant wins over the ADMIN role, and only while it is active. */
    @Test
    void someoneWhoIsBoth_answersAsADoctor_andAsAnAdminOnceTheGrantEnds() throws Exception {
        long visit = reported("Flu");
        long doctorGrant = staff.grant(admin, StaffType.DOCTOR, "ACTIVE");

        reply(admin, visit, "First").andExpect(status().isCreated());
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctorGrant);
        reply(admin, visit, "Second").andExpect(status().isCreated());

        assertThat(answers(visit)).extracting(a -> a.get("responded_as")).containsExactly("DOCTOR", "ADMIN");
    }

    @Test
    void severalReplies_areKeptInOrder() throws Exception {
        long visit = reported("Flu");
        reply(doctor, visit, "First").andExpect(status().isCreated());
        reply(admin, visit, "Second").andExpect(status().isCreated());
        reply(doctor, visit, "Third").andExpect(status().isCreated());

        JsonNode history = portal.json(visits.get(doctor.auth(), "/api/v1/patients/" + patient + "/visits"));

        assertThat(history.get(0).path("review").path("answers")).extracting(a -> a.path("body").asText())
                .containsExactly("First", "Second", "Third");
        assertThat(mapper.readTree(patientReads()).get(0).path("review").path("answers"))
                .extracting(a -> a.path("body").asText()).containsExactly("First", "Second", "Third");
    }

    @Test
    void aReplyToAVisitNobodyReported_is404() throws Exception {
        long unreviewed = visits.record(doctor.auth(), patient, "Flu");
        long confirmed = visits.record(doctor.auth(), patient, "Cough");
        confirm(confirmed);

        for (long visit : List.of(unreviewed, confirmed, 999_999_999L)) {
            refused(reply(doctor, visit, "Hello"), 404, "DISPUTE_NOT_FOUND");
        }
        assertThat(allAnswers()).isZero();
        assertThat(auditRows()).isZero();
    }

    @Test
    void anotherClinicsReport_is404() throws Exception {
        long visit = reported("Flu");
        long otherClinic = staff.verifiedClinic();

        for (StaffType type : List.of(StaffType.DOCTOR, StaffType.ADMIN)) {
            refused(reply(staff.active(otherClinic, type), visit, "Hello"), 404, "DISPUTE_NOT_FOUND");
        }
        assertThat(allAnswers()).isZero();
    }

    @Test
    void aNurseAndAReceptionist_are403() throws Exception {
        long visit = reported("Flu");

        reply(staff.active(clinic, StaffType.NURSE), visit, "Hello").andExpect(status().isForbidden());
        reply(desk, visit, "Hello").andExpect(status().isForbidden());

        assertThat(allAnswers()).isZero();
        assertThat(auditRows()).isZero();
    }

    @Test
    void aRevokedDoctor_writesNothing() throws Exception {
        long visit = reported("Flu");
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());

        refused(reply(doctor, visit, "Hello"), 403, "DOCTOR_GRANT_REQUIRED");

        assertThat(allAnswers()).isZero();
        assertThat(auditRows()).isZero();
    }

    @Test
    void aDoctorAnsweringTheirOwnReport_is409() throws Exception {
        long visit = reported("Flu");

        for (Member self : List.of(doctor, admin)) {
            becomesThePatient(self);
            refused(reply(asThePatient(self), visit, "You are wrong"), 409, "OWN_REPORT");
        }
        assertThat(allAnswers()).isZero();
        assertThat(auditRows()).isZero();
    }

    @Test
    void aReply_writesOneAuditRow() throws Exception {
        long visit = reported("Flu");

        reply(doctor, visit, "We are checking").andExpect(status().isCreated());

        assertThat(auditRows()).isOne();
        assertThat(jdbc.queryForMap("SELECT facility_id, user_id, person_id FROM access_log "
                + "WHERE patient_id = ? AND action = 'CLINIC_ANSWERED_DISPUTE'", patient))
                .containsEntry("facility_id", clinic).containsEntry("user_id", doctor.userId())
                .containsEntry("person_id", portal.personOf(patient));
    }

    /** Whitespace of any kind, which the database's check does not all know. */
    @Test
    void aBlankReply_is400() throws Exception {
        long visit = reported("Flu");

        for (String body : List.of("", "   ", "\n\t\r\n", "\u2003\u2028", "x".repeat(1001))) {
            reply(doctor, visit, body).andExpect(status().isBadRequest());
        }
        visits.post(doctor.auth(), path(visit), Map.of()).andExpect(status().isBadRequest());

        assertThat(allAnswers()).isZero();
        assertThat(auditRows()).isZero();
        reply(doctor, visit, "x".repeat(1000)).andExpect(status().isCreated());
    }

    @Test
    void aReportOnAVersionSinceVoided_canStillBeReplied() throws Exception {
        long visit = reported("Flu");
        voidIt(visit, "Entered twice");

        reply(admin, visit, "Sorry about that").andExpect(status().isCreated());

        assertThat(answers(visit)).extracting(a -> a.get("kind")).containsExactly("WITHDRAWAL", "REPLY");
    }

    @Test
    void correcting_answersEveryOpenReportOfThatVisit_once() throws Exception {
        long original = reported("Flu");
        long first = insertCorrection(original);
        dispute(first);
        long second = insertCorrection(first);
        dispute(second);
        reply(admin, second, "Already answered").andExpect(status().isCreated());
        long otherVisit = reported("Cough");

        long third = amend(second, "  X-ray came back \n");

        for (long version : List.of(original, first)) {
            assertThat(answers(version))
                    .containsExactly(row("DOCTOR", "CORRECTION", "X-ray came back", doctor));
        }
        assertThat(answers(second)).extracting(a -> a.get("kind")).containsExactly("REPLY");
        assertThat(answers(third)).isEmpty();
        assertThat(answers(otherVisit)).isEmpty();

        amend(third, "Second X-ray");

        assertThat(allAnswers()).isEqualTo(3);
    }

    /** A voided version still joins its family: the walk goes up through it and down past it. */
    @Test
    void correcting_reachesAReportAcrossAVoidedVersion() throws Exception {
        long original = reported("Flu");
        long branch = insertCorrection(original);
        dispute(branch);
        long middle = insertCorrection(original);
        long last = insertCorrection(middle);
        jdbc.update("INSERT INTO voided_visit (facility_id, visit_id, voided_by, reason) VALUES (?, ?, ?, 'Typo')",
                clinic, middle, admin.userId());

        amend(last, "X-ray came back");

        assertThat(answers(original)).extracting(a -> a.get("kind")).containsExactly("CORRECTION");
        assertThat(answers(branch)).extracting(a -> a.get("kind")).containsExactly("CORRECTION");
    }

    /** REV-5: a correction that was voided no longer answers, so the next one does, once. */
    @Test
    void correcting_answersAgain_onlyOnceTheAnsweringCorrectionIsVoided() throws Exception {
        long visit = reported("Flu");
        long first = amend(visit, "X-ray came back");
        voidIt(first, "Typo");

        long second = amend(visit, "Second X-ray");
        amend(second, "Third X-ray");

        assertThat(answers(visit)).containsExactly(row("DOCTOR", "CORRECTION", "X-ray came back", doctor),
                row("DOCTOR", "CORRECTION", "Second X-ray", doctor));
        assertThat(correctionsNamed(visit)).containsExactly(first, second);
    }

    @Test
    void aReply_stillAnswers_whenTheCorrectionIsVoided() throws Exception {
        long visit = reported("Flu");
        long first = amend(visit, "X-ray came back");
        reply(doctor, visit, "We are checking").andExpect(status().isCreated());
        voidIt(first, "Typo");

        amend(visit, "Second X-ray");

        assertThat(answers(visit)).extracting(a -> a.get("body")).containsExactly("X-ray came back", "We are checking");
    }

    /** In a chain, the answer goes with the correction that wrote it, not with the one in between. */
    @Test
    void anAnswer_namesTheCorrectionThatWroteIt() throws Exception {
        long visit = reported("Flu");
        long middle = insertCorrection(visit);
        long last = amend(middle, "X-ray came back");

        assertThat(correctionsNamed(visit)).containsExactly(last);

        voidIt(middle, "Typo");
        amend(last, "Second X-ray");

        assertThat(correctionsNamed(visit)).containsExactly(last);
        assertThat(portalAnswers(visit)).containsExactly("X-ray came back");

        voidIt(last, "Typo");

        assertThat(portalAnswers(visit)).isEmpty();
    }

    /** REV-9: only the patient's view leaves the answer out. */
    @Test
    void theDoctorsHistory_keepsAVoidedCorrectionsAnswer() throws Exception {
        long visit = reported("Flu");
        voidIt(amend(visit, "X-ray came back"), "Typo");
        amend(visit, "Second X-ray");

        JsonNode history = portal.json(visits.get(doctor.auth(), "/api/v1/patients/" + patient + "/visits"));

        assertThat(history).hasSize(1);
        assertThat(history.get(0).path("id").asLong()).isEqualTo(visit);
        assertThat(history.get(0).path("review").path("answers")).extracting(a -> a.path("body").asText())
                .containsExactly("X-ray came back", "Second X-ray");
    }

    @Test
    void voidingAReportedVersion_answersIt_alsoWhenAnsweredBefore() throws Exception {
        long visit = reported("Flu");
        reply(doctor, visit, "We are checking").andExpect(status().isCreated());

        voidIt(visit, "  Wrong patient  ");

        assertThat(answers(visit)).containsExactly(row("DOCTOR", "REPLY", "We are checking", doctor),
                row("ADMIN", "WITHDRAWAL", "Wrong patient", admin));
    }

    @Test
    void voidingAVisitNobodyReported_writesNoAnswer() throws Exception {
        long unreviewed = visits.record(doctor.auth(), patient, "Flu");
        long confirmed = visits.record(doctor.auth(), patient, "Cough");
        confirm(confirmed);

        voidIt(unreviewed, "Wrong patient");
        voidIt(confirmed, "Wrong patient");

        assertThat(allAnswers()).isZero();
    }

    // ------------------------------------------------------------------

    /** A visit recorded by the doctor and reported by the patient. */
    private long reported(String diagnosis) throws Exception {
        long visit = visits.record(doctor.auth(), patient, diagnosis);
        dispute(visit);
        return visit;
    }

    private void dispute(long visit) throws Exception {
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/dispute").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"I_DID_NOT_ATTEND\"}"))
                .andExpect(status().isCreated());
    }

    private void confirm(long visit) throws Exception {
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/confirm").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated());
    }

    private String patientReads() throws Exception {
        return mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String path(long visit) {
        return "/api/v1/visits/" + visit + "/dispute/responses";
    }

    private ResultActions reply(Member member, long visit, String body) throws Exception {
        return visits.post(member.auth(), path(visit), Map.of("body", body));
    }

    private void refused(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private long amend(long visit, String reason) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/visits/" + visit + "/amend",
                        Map.of("diagnosis", "Bronchitis", "amendment_reason", reason))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void voidIt(long visit, String reason) throws Exception {
        visits.post(admin.auth(), "/api/v1/visits/" + visit + "/void", Map.of("reason", reason))
                .andExpect(status().isOk());
    }

    /** A correction written straight to the table, so it answers nothing. */
    private long insertCorrection(long original) {
        return jdbc.queryForObject("""
                INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis, amends_visit_id,
                                   amendment_reason)
                SELECT facility_id, patient_id, doctor_id, visit_datetime, diagnosis, id, 'Typo'
                FROM visit WHERE id = ? RETURNING id""", Long.class, original);
    }

    /** The member's login and grants now belong to the patient's own person. */
    private void becomesThePatient(Member member) {
        long person = portal.personOf(patient);
        // One person has one login per clinic, so the one before gives the person up.
        jdbc.update("UPDATE app_user SET person_id = ? WHERE facility_id = ? AND person_id = ?",
                jdbc.queryForObject("INSERT INTO person (full_name) VALUES ('Staff Person') RETURNING id", Long.class),
                clinic, person);
        jdbc.update("UPDATE app_user SET person_id = ? WHERE id = ?", person, member.userId());
        jdbc.update("UPDATE staff_role SET person_id = ? WHERE id = ?", person, member.grantId());
    }

    private Member asThePatient(Member member) {
        return new Member(clinic, portal.personOf(patient), member.userId(), member.grantId(), member.type());
    }

    /** The answers to the report on this version, oldest first. */
    private List<Map<String, Object>> answers(long visit) {
        return jdbc.queryForList("""
                SELECT a.facility_id, a.responding_staff_id, a.responded_as, a.kind, a.body
                FROM visit_review_response a JOIN visit_review r ON r.id = a.visit_review_id
                WHERE r.visit_id = ? ORDER BY a.id""", visit);
    }

    /** The correction each of those answers names. */
    private List<Long> correctionsNamed(long visit) {
        return jdbc.queryForList("""
                SELECT a.correction_visit_id
                FROM visit_review_response a JOIN visit_review r ON r.id = a.visit_review_id
                WHERE r.visit_id = ? ORDER BY a.id""", Long.class, visit);
    }

    /** What the patient reads as answers to the report on this visit. */
    private List<String> portalAnswers(long visit) throws Exception {
        for (JsonNode entry : mapper.readTree(patientReads())) {
            if (entry.path("id").asLong() == visit) {
                return entry.path("review").path("answers").findValuesAsText("body");
            }
        }
        throw new AssertionError("no visit " + visit);
    }

    private Map<String, Object> row(String as, String kind, String body, Member by) {
        return Map.of("facility_id", clinic, "responding_staff_id", by.userId(), "responded_as", as,
                "kind", kind, "body", body);
    }

    private int allAnswers() {
        return jdbc.queryForObject("SELECT count(*) FROM visit_review_response WHERE facility_id = ?",
                Integer.class, clinic);
    }

    private int auditRows() {
        return portal.auditRows(patient, "CLINIC_ANSWERED_DISPUTE");
    }
}
