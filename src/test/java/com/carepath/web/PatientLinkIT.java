package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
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

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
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

/** A doctor links an emergency file to the patient's own, and what staff see then (EMG-4, 11, 12, 14 to 16). */
@AutoConfigureMockMvc
class PatientLinkIT extends IntegrationTest {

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

    private StaffFixtures staff;
    private PatientFixtures patients;
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member nurse;
    private Member desk;
    private Member admin;
    private long main;
    private long emergency;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        admin = staff.active(clinic, StaffType.ADMIN);
        main = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        emergency = patients.openWithoutId(nurse.auth(), Map.of("full_name", "Mona Ali", "phone", "01001234568"));
    }

    @Test
    void linking_showsTheEmergencyVisitsInTheMainFile() throws Exception {
        long before = visits.record(doctor.auth(), main, "Flu");
        long emergencyVisit = visits.record(doctor.auth(), emergency, "Head injury");
        long after = visits.record(doctor.auth(), main, "Check-up");
        long correction = amend(doctor, emergencyVisit);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM visit WHERE facility_id = ? ORDER BY id",
                clinic);

        link(doctor, emergency, main).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(emergency))
                .andExpect(jsonPath("$.identifier_type").value("NONE"))
                .andExpect(jsonPath("$.linked_to.id").value(main))
                .andExpect(jsonPath("$.linked_to.file_no").value(1))
                .andExpect(jsonPath("$.linked_files").doesNotExist());

        JsonNode history = history(main);
        assertThat(ids(history)).containsExactly(after, emergencyVisit, before);
        assertThat(history.get(0).has("from_file")).isFalse();
        assertThat(history.get(1).path("from_file")).isEqualTo(mapper.valueToTree(
                Map.of("id", (int) emergency, "file_no", 2)));
        assertThat(history.get(1).path("amendments")).extracting(a -> a.path("id").asLong())
                .containsExactly(correction);
        JsonNode own = history(emergency);
        assertThat(ids(own)).containsExactly(emergencyVisit);
        assertThat(own.get(0).has("from_file")).isFalse();
        visits.get(desk.auth(), "/api/v1/patients/" + main).andExpect(status().isOk())
                .andExpect(jsonPath("$.linked_files.length()").value(1))
                .andExpect(jsonPath("$.linked_files[0].id").value(emergency))
                .andExpect(jsonPath("$.linked_files[0].file_no").value(2))
                .andExpect(jsonPath("$.linked_to").doesNotExist());
        assertThat(jdbc.queryForList("SELECT * FROM visit WHERE facility_id = ? ORDER BY id", clinic))
                .isEqualTo(rows);
    }

    /** EMG-16. */
    @Test
    void linkingAndReading_writeOneRowOnEachFile() throws Exception {
        linked();
        history(main);
        history(emergency);
        unlink(doctor, emergency).andExpect(status().isOk());

        assertThat(actions(main)).containsExactly("REGISTER_PATIENT", "PATIENT_FILES_LINKED", "VIEW_VISIT_HISTORY",
                "PATIENT_FILES_UNLINKED");
        assertThat(actions(emergency)).containsExactly("REGISTER_PATIENT", "PATIENT_FILES_LINKED",
                "VIEW_VISIT_HISTORY", "VIEW_VISIT_HISTORY", "PATIENT_FILES_UNLINKED");
    }

    @Test
    void undoing_putsEverythingBack() throws Exception {
        long own = visits.record(doctor.auth(), main, "Flu");
        long emergencyVisit = visits.record(doctor.auth(), emergency, "Head injury");
        linked();
        assertThat(waiting()).isEmpty();

        unlink(doctor, emergency).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(emergency))
                .andExpect(jsonPath("$.linked_to").doesNotExist());

        assertThat(ids(history(main))).containsExactly(own);
        assertThat(ids(history(emergency))).containsExactly(emergencyVisit);
        assertThat(waiting()).containsExactly(emergency);
        visits.get(desk.auth(), "/api/v1/patients/" + main).andExpect(jsonPath("$.linked_files").doesNotExist());
    }

    @Test
    void severalFiles_linkToOneMainFile() throws Exception {
        long second = patients.openWithoutId(nurse.auth(), Map.of());
        long one = visits.record(doctor.auth(), emergency, "Head injury");
        long two = visits.record(doctor.auth(), second, "Fall");
        linked();
        link(doctor, second, main).andExpect(status().isOk());

        assertThat(ids(history(main))).containsExactly(two, one);
        visits.get(desk.auth(), "/api/v1/patients/" + main)
                .andExpect(jsonPath("$.linked_files[0].file_no").value(2))
                .andExpect(jsonPath("$.linked_files[1].file_no").value(3));
    }

    /** EMG-12. */
    @Test
    void aLinkedFile_takesNoNewVisits_noIdAndNoSecondLink() throws Exception {
        long visit = visits.record(doctor.auth(), emergency, "Head injury");
        linked();

        refused(visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/visits", Map.of("diagnosis", "Flu")),
                "PATIENT_FILE_LINKED");
        refused(send(emergency + "/identity", desk, PatientFixtures.byNationalId(PatientFixtures.nationalId(1981),
                "Omar Said", "01009998888")), "PATIENT_FILE_LINKED");
        refused(link(doctor, emergency, main), "PATIENT_FILE_LINKED");
        amend(doctor, visit);
        visits.record(doctor.auth(), main, "Check-up");
    }

    @Test
    void aLinkedFile_leavesTheListTheNameSearchAndTheWarning() throws Exception {
        linked();

        assertThat(waiting()).isEmpty();
        visits.get(desk.auth(), "/api/v1/patients/search?q=mona&phone=01001234568").andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        visits.get(desk.auth(), "/api/v1/patients/search?file_no=2")
                .andExpect(jsonPath("$.items[0].id").value(emergency));
        visits.post(nurse.auth(), "/api/v1/patients/without-id", Map.of("full_name", "Mona Ali",
                "phone", "01001234568")).andExpect(status().isCreated());
    }

    /** EMG-11: a main file always has an ID and a linked one never does, so links form no chain. */
    @Test
    void theMainFileNeedsAnId_andTheOtherHasNone() throws Exception {
        long waiting = patients.openWithoutId(nurse.auth(), Map.of());
        long other = patients.register(desk.auth(), PatientFixtures.nationalId(1975), "Omar Said", "01009998888");

        refused(link(doctor, emergency, waiting), "PATIENT_LINK_NEEDS_ID");
        refused(link(doctor, emergency, emergency), "PATIENT_LINK_NEEDS_ID");
        refused(link(doctor, other, main), "PATIENT_HAS_ID");
        refused(unlink(doctor, emergency), "PATIENT_NOT_LINKED");
        refused(unlink(doctor, main), "PATIENT_NOT_LINKED");
        send(emergency + "/link", doctor, Map.of()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.main_patient_id").exists());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ? "
                + "AND main_patient_id IS NOT NULL", Integer.class, clinic)).isZero();
    }

    @Test
    void anotherClinicsFile_is404OnEitherSide() throws Exception {
        long elsewhere = staff.verifiedClinic();
        Member theirNurse = staff.active(elsewhere, StaffType.NURSE);
        Member theirDoctor = staff.active(elsewhere, StaffType.DOCTOR);
        long theirMain = patients.register(theirNurse.auth(), PatientFixtures.nationalId(1981), "Omar", "01009998888");
        long theirEmergency = patients.openWithoutId(theirNurse.auth(), Map.of());

        for (ResultActions answer : List.of(link(doctor, emergency, theirMain), link(doctor, theirEmergency, main),
                unlink(doctor, theirEmergency), link(theirDoctor, emergency, theirMain))) {
            answer.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        }
    }

    @Test
    void onlyADoctorLinks() throws Exception {
        for (Member other : List.of(nurse, desk, admin)) {
            link(other, emergency, main).andExpect(status().isForbidden());
            unlink(other, emergency).andExpect(status().isForbidden());
        }
        Member gone = staff.active(clinic, StaffType.DOCTOR);
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", gone.grantId());
        link(gone, emergency, main).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        linked();
        unlink(gone, emergency).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
    }

    /** EMG-14: the doctor on duty was the emergency patient. */
    @Test
    void whoeverWasThePatient_cannotCorrectOrAnswer() throws Exception {
        long visit = visits.record(doctor.auth(), emergency, "Head injury");
        linked();
        report(visit);
        Member patientDoctor = staff.active(clinic, StaffType.DOCTOR);
        Member patientAdmin = staff.active(clinic, StaffType.ADMIN);
        for (Member self : List.of(patientDoctor, patientAdmin)) {
            jdbc.update("UPDATE patient SET person_id = ? WHERE id = ?", self.personId(), main);
            jdbc.update("UPDATE patient_account SET person_id = ? WHERE id = (SELECT created_by_account_id "
                    + "FROM visit_review WHERE visit_id = ?)", self.personId(), visit);
            if (self == patientDoctor) {
                refused(visits.post(self.auth(), "/api/v1/visits/" + visit + "/amend",
                        Map.of("diagnosis", "Flu", "amendment_reason", "Typo")), "SELF_VISIT");
            } else {
                refused(visits.post(self.auth(), "/api/v1/visits/" + visit + "/dispute/withdraw",
                        Map.of("reason", "Wrong patient")), "OWN_REPORT");
                refused(visits.post(self.auth(), "/api/v1/visits/" + visit + "/void",
                        Map.of("reason", "Wrong patient")), "OWN_REPORT");
            }
            refused(visits.post(self.auth(), "/api/v1/visits/" + visit + "/dispute/responses",
                    Map.of("body", "We are checking")), "OWN_REPORT");
        }
    }

    /** EMG-15. */
    @Test
    void reports_nameTheMainFile() throws Exception {
        long visit = visits.record(doctor.auth(), emergency, "Head injury");
        linked();
        report(visit);

        visits.get(admin.auth(), "/api/v1/clinic/disputes").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].visit_id").value(visit))
                .andExpect(jsonPath("$.items[0].file_no").value(1));
        assertThat(actions(main)).endsWith("DISPUTE_LIST_VIEWED");
        assertThat(actions(emergency)).doesNotContain("DISPUTE_LIST_VIEWED");

        unlink(doctor, emergency).andExpect(status().isOk());
        visits.get(admin.auth(), "/api/v1/clinic/disputes?unanswered=false")
                .andExpect(jsonPath("$.items[0].file_no").value(2));
        assertThat(actions(emergency)).endsWith("DISPUTE_LIST_VIEWED");
    }

    @Test
    void linkingAndAddingTheIdAtOnce_oneWins() throws Exception {
        for (int round = 0; round < 10; round++) {
            long file = patients.openWithoutId(nurse.auth(), Map.of());
            Map<String, Object> id = PatientFixtures.byNationalId(PatientFixtures.nationalId(1982),
                    "Round " + round, "01001234567");

            List<String> answers = atOnce(() -> outcome(link(doctor, file, main)),
                    () -> outcome(send(file + "/identity", desk, id)));

            Map<String, Object> row = jdbc.queryForMap("SELECT identifier_type, main_patient_id FROM patient "
                    + "WHERE id = ?", file);
            if (row.get("main_patient_id") == null) {
                assertThat(answers).as("round " + round).containsExactly("PATIENT_HAS_ID", "done");
                assertThat(row).containsEntry("identifier_type", "NATIONAL_ID");
            } else {
                assertThat(answers).as("round " + round).containsExactly("done", "PATIENT_FILE_LINKED");
                assertThat(row).containsEntry("identifier_type", "NONE");
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private void linked() throws Exception {
        link(doctor, emergency, main).andExpect(status().isOk());
    }

    private ResultActions link(Member who, long file, long mainFile) throws Exception {
        return send(file + "/link", who, Map.of("main_patient_id", mainFile));
    }

    private ResultActions unlink(Member who, long file) throws Exception {
        return mockMvc.perform(post("/api/v1/patients/" + file + "/unlink").with(who.auth()));
    }

    private ResultActions send(String path, Member who, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/patients/" + path).with(who.auth())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private static void refused(ResultActions answer, String code) throws Exception {
        answer.andExpect(jsonPath("$.code").value(code));
    }

    private long amend(Member who, long visit) throws Exception {
        return mapper.readTree(visits.post(who.auth(), "/api/v1/visits/" + visit + "/amend",
                        Map.of("diagnosis", "Concussion", "amendment_reason", "X-ray came back"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }

    /** The patient's report on this visit, straight into the table: the portal has its own tests. */
    private void report(long visit) {
        Long account = jdbc.queryForObject("INSERT INTO patient_account (person_id, status) "
                + "SELECT person_id, 'PENDING_SETUP' FROM patient WHERE id = ? RETURNING id", Long.class, main);
        jdbc.update("INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, created_by_account_id) "
                + "VALUES (?, ?, 'DISPUTED', 'I_DID_NOT_ATTEND', ?)", clinic, visit, account);
    }

    private JsonNode history(long patientId) throws Exception {
        return json(visits.get(doctor.auth(), "/api/v1/patients/" + patientId + "/visits")
                .andExpect(status().isOk()));
    }

    private List<Long> waiting() throws Exception {
        return ids(json(visits.get(desk.auth(), "/api/v1/patients/without-id")).path("items"));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static List<Long> ids(JsonNode rows) {
        List<Long> ids = new ArrayList<>();
        rows.forEach(row -> ids.add(row.path("id").asLong()));
        return ids;
    }

    private List<String> actions(long patientId) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? "
                + "AND action NOT IN ('CREATE_VISIT', 'AMEND_VISIT', 'SEARCH_RESULT_SHOWN') ORDER BY id",
                String.class, patientId);
    }

    /** The refusal's code, or "done". */
    private String outcome(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getStatus() < 300 ? "done" : json(result).path("code").asText();
    }

    private static List<String> atOnce(Callable<String> one, Callable<String> two) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> calls = new ArrayList<>();
            for (Callable<String> call : List.of(one, two)) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<String> answers = new ArrayList<>();
            for (Future<String> call : calls) {
                answers.add(call.get(30, TimeUnit.SECONDS));
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }
}
