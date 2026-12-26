package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** What the patient sees of an emergency file that a doctor linked to theirs (EMG-13). */
@AutoConfigureMockMvc
class PortalLinkedFileIT extends IntegrationTest {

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

    private PortalFixtures portal;
    private VisitFixtures visits;
    private PatientFixtures patients;
    private Member doctor;
    private Member admin;
    private Member colleague;
    private long main;
    private long emergency;
    private long emergencyVisit;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        long clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        admin = staff.active(clinic, StaffType.ADMIN);
        colleague = staff.active(clinic, StaffType.ADMIN);
        main = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        emergency = patients.openWithoutId(doctor.auth(), Map.of());
        emergencyVisit = record(Map.of("diagnosis", "Head injury", "notes", "Watch for vomiting"));
        token = jwt.issuePatient(portal.activeAccount(doctor, main, PortalFixtures.email(), "hash"), 0);
    }

    @Test
    void aLinkedVisit_isInThePatientsList_andOpens() throws Exception {
        long own = visits.record(doctor.auth(), main, "Flu");
        assertThat(ids(list())).containsExactly(own);
        open(emergencyVisit).andExpect(status().isNotFound());
        int before = portal.auditRows(main, "PORTAL_VIEW_HISTORY");

        linked();

        assertThat(ids(list())).containsExactly(own, emergencyVisit);
        open(emergencyVisit).andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnosis").value("Head injury"))
                .andExpect(jsonPath("$.notes").value("Watch for vomiting"));
        assertThat(portal.auditRows(main, "PORTAL_VIEW_HISTORY")).isEqualTo(before + 1);
        assertThat(jdbc.queryForList("SELECT patient_id, person_id FROM access_log WHERE action = 'PORTAL_VIEW_VISIT' "
                + "AND facility_id = ?", doctor.facilityId())).singleElement().isEqualTo(
                Map.of("patient_id", main, "person_id", portal.personOf(main)));
    }

    @Test
    void aHiddenVisit_staysHidden() throws Exception {
        long hidden = record(Map.of("diagnosis", "Private", "patient_visible", false));
        linked();

        assertThat(ids(list())).containsExactly(emergencyVisit);
        open(hidden).andExpect(status().isNotFound());
    }

    @Test
    void thePatientCanReportIt_andReadsTheAnswer() throws Exception {
        linked();
        report().andExpect(status().isCreated());
        visits.post(admin.auth(), "/api/v1/visits/" + emergencyVisit + "/dispute/responses",
                Map.of("body", "We are checking")).andExpect(status().isCreated());

        open(emergencyVisit).andExpect(jsonPath("$.review.state").value("DISPUTED"))
                .andExpect(jsonPath("$.review.answers[0].body").value("We are checking"));
        assertThat(portal.auditRows(main, "PATIENT_REVIEW_DISPUTED")).isOne();
    }

    /** Review Focus 4: a wrong link leaves nothing of a stranger in the portal, and loses nothing at the clinic. */
    @Test
    void afterAnUndo_itIsGone() throws Exception {
        linked();
        assertThat(ids(list())).containsExactly(emergencyVisit);
        report().andExpect(status().isCreated());

        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/unlink", Map.of()).andExpect(status().isOk());

        assertThat(list()).isEmpty();
        for (ResultActions answer : List.of(open(emergencyVisit), report(), send("confirm", null))) {
            answer.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
        }
        visits.get(doctor.auth(), "/api/v1/patients/" + emergency + "/visits").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(emergencyVisit))
                .andExpect(jsonPath("$[0].review.state").value("DISPUTED"));
        visits.get(admin.auth(), "/api/v1/clinic/disputes?unanswered=false").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].visit_id").value(emergencyVisit));
    }

    /** A report belongs to who wrote it: the next patient of the visit neither reads it nor is held to it. */
    @ParameterizedTest
    @ValueSource(strings = {"linked to the right patient", "its own ID added"})
    void afterAWrongLink_theRightPatientStartsClean(String then) throws Exception {
        linked();
        send("dispute", Map.of("reason", "OTHER", "detail", "Mona's own words")).andExpect(status().isCreated());
        reply("An answer to Mona").andExpect(status().isCreated());
        unlinked();
        long file = rightPatient(then);
        String mona = token;
        token = jwt.issuePatient(portal.activeAccount(doctor, file, PortalFixtures.email(), "hash"), 0);

        assertThat(ids(list())).containsExactly(emergencyVisit);
        assertThat(list().toString() + portal.json(open(emergencyVisit))).doesNotContain("Mona", "review");

        report().andExpect(status().isCreated());
        report().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VISIT_ALREADY_REVIEWED"));
        assertThat(unansweredCount()).isOne();
        JsonNode reports = reports();
        assertThat(reports).hasSize(2);
        assertThat(reports.get(0).path("link_undone").asBoolean()).isFalse();
        assertThat(reports.get(0).path("answers")).isEmpty();
        assertThat(reports.get(1).path("link_undone").asBoolean()).isTrue();
        assertThat(reports.get(1).path("detail").asText()).isEqualTo("Mona's own words");
        assertThat(reports.get(0).path("id").asLong()).isGreaterThan(reports.get(1).path("id").asLong());

        reply("An answer to the right patient").andExpect(status().isCreated());
        open(emergencyVisit).andExpect(jsonPath("$.review.answers.length()").value(1))
                .andExpect(jsonPath("$.review.answers[0].body").value("An answer to the right patient"));
        assertThat(reports().get(1).path("answers")).hasSize(1);
        visits.get(doctor.auth(), "/api/v1/patients/" + file + "/visits").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].review.reason").value("I_DID_NOT_ATTEND"))
                .andExpect(jsonPath("$[0].review.link_undone").value(false));
        token = mona;
        assertThat(list()).isEmpty();
    }

    /** A withdrawn visit shows only to the patient whose report had it withdrawn. */
    @Test
    void aVisitWithdrawnOnTheWrongPatientsReport_isNotShownToTheNext() throws Exception {
        linked();
        report().andExpect(status().isCreated());
        visits.post(admin.auth(), "/api/v1/visits/" + emergencyVisit + "/dispute/withdraw",
                Map.of("reason", "Entered by mistake")).andExpect(status().isNoContent());
        assertThat(list()).hasSize(1);
        unlinked();
        token = jwt.issuePatient(portal.activeAccount(doctor, rightPatient("linked to the right patient"),
                PortalFixtures.email(), "hash"), 0);

        assertThat(list()).isEmpty();
    }

    /** Nobody is left to read an answer, and "I did not attend" was true of whoever wrote it. */
    @Test
    void afterAnUndo_theReportIsClosed_untilTheLinkIsBack() throws Exception {
        linked();
        report().andExpect(status().isCreated());
        assertThat(unansweredCount()).isOne();
        unlinked();

        assertThat(unansweredCount()).isZero();
        assertThat(portal.json(visits.get(admin.auth(), "/api/v1/clinic/disputes?unanswered=true")).path("items"))
                .isEmpty();
        assertThat(reports()).singleElement().satisfies(report -> {
            assertThat(report.path("link_undone").asBoolean()).isTrue();
            assertThat(report.path("answered").asBoolean()).isFalse();
        });
        for (ResultActions answer : List.of(reply("Sorry"), withdraw(admin))) {
            answer.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DISPUTE_NOT_FOUND"));
        }
        visits.get(doctor.auth(), "/api/v1/patients/" + emergency + "/visits")
                .andExpect(jsonPath("$[0].review.link_undone").value(true));
        visits.post(doctor.auth(), "/api/v1/visits/" + emergencyVisit + "/amend",
                Map.of("notes", "Stitches", "amendment_reason", "Left out")).andExpect(status().isCreated());
        assertThat(reports().get(0).path("answers")).isEmpty();

        linked();
        assertThat(reports().get(0).path("link_undone").asBoolean()).isFalse();
        reply("We are checking").andExpect(status().isCreated());
    }

    /** REV-6 holds after an undo: whoever reported the visit as a patient never decides on it as staff. */
    @Test
    void whoeverReportedIt_cannotRemoveIt_afterAnUndo() throws Exception {
        jdbc.update("UPDATE patient_account SET person_id = ? WHERE person_id = ?", admin.personId(),
                portal.personOf(main));
        jdbc.update("UPDATE patient SET person_id = ? WHERE id = ?", admin.personId(), main);
        linked();
        report().andExpect(status().isCreated());
        withdraw(admin).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OWN_REPORT"));
        unlinked();

        reply("Fine").andExpect(status().isNotFound());
        withdraw(admin).andExpect(status().isNotFound());
        voidIt(admin).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OWN_REPORT"));
        token = jwt.issuePatient(portal.activeAccount(doctor, rightPatient("linked to the right patient"),
                PortalFixtures.email(), "hash"), 0);
        report().andExpect(status().isCreated());
        withdraw(admin).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OWN_REPORT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM voided_visit WHERE visit_id = ?", Integer.class,
                emergencyVisit)).isZero();

        withdraw(colleague).andExpect(status().isNoContent());
    }

    @Test
    void removedAccess_hidesBoth() throws Exception {
        visits.record(doctor.auth(), main, "Flu");
        linked();
        assertThat(list()).hasSize(2);

        portal.remove(admin, main, "Asked for it").andExpect(status().isOk());

        assertThat(list()).isEmpty();
        open(emergencyVisit).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private long record(Map<String, Object> body) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/visits", body)
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void linked() throws Exception {
        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());
    }

    private void unlinked() throws Exception {
        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/unlink", Map.of()).andExpect(status().isOk());
    }

    /** Gives the emergency file to the patient it is really about; returns the file that has the ID. */
    private long rightPatient(String how) throws Exception {
        if (how.startsWith("linked")) {
            long sara = patients.register(doctor.auth(), PatientFixtures.nationalId(1981), "Sara Omar", "01001234599");
            visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", sara))
                    .andExpect(status().isOk());
            return sara;
        }
        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/identity", PatientFixtures.byNationalId(
                PatientFixtures.nationalId(1983), "Hana Nabil", "01001234588")).andExpect(status().isOk());
        return emergency;
    }

    private ResultActions reply(String body) throws Exception {
        return visits.post(admin.auth(), "/api/v1/visits/" + emergencyVisit + "/dispute/responses",
                Map.of("body", body));
    }

    private ResultActions withdraw(Member who) throws Exception {
        return visits.post(who.auth(), "/api/v1/visits/" + emergencyVisit + "/dispute/withdraw",
                Map.of("reason", "Entered by mistake"));
    }

    private ResultActions voidIt(Member who) throws Exception {
        return visits.post(who.auth(), "/api/v1/visits/" + emergencyVisit + "/void",
                Map.of("reason", "Entered by mistake"));
    }

    private JsonNode reports() throws Exception {
        return portal.json(visits.get(admin.auth(), "/api/v1/clinic/disputes?unanswered=false").andExpect(status().isOk()))
                .path("items");
    }

    private int unansweredCount() throws Exception {
        return portal.json(visits.get(admin.auth(), "/api/v1/clinic/disputes/count")).path("unanswered").asInt();
    }

    private JsonNode list() throws Exception {
        return portal.json(mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
    }

    private ResultActions open(long visit) throws Exception {
        return mockMvc.perform(get("/api/v1/portal/visits/" + visit).header("Authorization", "Bearer " + token));
    }

    private ResultActions report() throws Exception {
        return send("dispute", Map.of("reason", "I_DID_NOT_ATTEND"));
    }

    private ResultActions send(String action, Map<String, Object> body) throws Exception {
        var request = post("/api/v1/portal/visits/" + emergencyVisit + "/" + action)
                .header("Authorization", "Bearer " + token);
        return mockMvc.perform(body == null ? request
                : request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private static List<Long> ids(JsonNode rows) {
        List<Long> ids = new ArrayList<>();
        rows.forEach(row -> ids.add(row.path("id").asLong()));
        return ids;
    }
}
