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
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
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
    private Member doctor;
    private Member admin;
    private long main;
    private long emergency;
    private long emergencyVisit;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        long clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        admin = staff.active(clinic, StaffType.ADMIN);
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
        visits.get(admin.auth(), "/api/v1/clinic/disputes").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].visit_id").value(emergencyVisit));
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
