package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Voiding a visit: one row in voided_visit, the visit untouched (VIS-R9, SEC-R5). */
@AutoConfigureMockMvc
class VisitVoidIT extends IntegrationTest {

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
    private VisitFixtures visits;
    private PatientFixtures patients;
    private long clinic;
    private Member doctor;
    private Member admin;
    private Member desk;
    private long patient;
    private long visit;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        admin = staff.active(clinic, StaffType.ADMIN);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        patient = patients.register(desk.auth(), PatientFixtures.nationalId(1972), "Mona Ali", "01001234567");
        visit = visits.record(doctor.auth(), patient, "Flu");
    }

    @Test
    void void_returns200_andTheVisitRowIsUnchanged() throws Exception {
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM visit WHERE id = ?", visit);

        voidIt(admin, visit, "  Wrong patient  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visit_id").value(visit))
                .andExpect(jsonPath("$.patient_id").value(patient))
                .andExpect(jsonPath("$.reason").value("Wrong patient"))
                .andExpect(jsonPath("$.voided_by").value(admin.userId()))
                .andExpect(jsonPath("$.voided_at").exists());

        assertThat(jdbc.queryForMap("SELECT * FROM visit WHERE id = ?", visit)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM voided_visit WHERE visit_id = ?", Integer.class, visit))
                .isEqualTo(1);
    }

    @Test
    void void_twice_is409_VISIT_ALREADY_VOIDED() throws Exception {
        voidIt(admin, visit, "Wrong patient").andExpect(status().isOk());
        voidIt(admin, visit, "Again")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_ALREADY_VOIDED"));
    }

    @Test
    void void_concurrently_oneWinsAndOneIs409() throws Exception {
        for (int round = 0; round < 10; round++) {
            long target = visits.record(doctor.auth(), patient, "Round " + round);
            Member second = staff.active(clinic, StaffType.ADMIN);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Integer> statuses = new ArrayList<>();
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> race(start, admin, target)),
                        pool.submit(() -> race(start, second, target)));
                start.countDown();
                for (Future<Integer> call : calls) {
                    statuses.add(call.get(30, TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM voided_visit WHERE visit_id = ?",
                    Integer.class, target)).as("round " + round).isEqualTo(1);
        }
    }

    @Test
    void void_withABlankReason_is400() throws Exception {
        voidIt(admin, visit, "   ").andExpect(status().isBadRequest());
        assertThat(voids()).isZero();
    }

    /** The patient reads the reason of a reported visit, so an em space or a line separator isn't one. */
    @Test
    void void_withAReasonOfOnlyWhitespace_is400() throws Exception {
        voidIt(admin, visit, "\u2003\u2028").andExpect(status().isBadRequest());
        assertThat(voids()).isZero();
    }

    @Test
    void void_reasonOver1000_is400() throws Exception {
        voidIt(admin, visit, "x".repeat(1001)).andExpect(status().isBadRequest());
        assertThat(voids()).isZero();
    }

    @Test
    void void_byADoctor_is403() throws Exception {
        voidIt(doctor, visit, "Wrong patient").andExpect(status().isForbidden());
        assertThat(voids()).isZero();
    }

    @Test
    void void_ofAnotherClinicsVisit_is404() throws Exception {
        Member otherAdmin = staff.active(staff.verifiedClinic(), StaffType.ADMIN);
        voidIt(otherAdmin, visit, "Wrong patient")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
        assertThat(voids()).isZero();
    }

    @Test
    void void_responseHasNoDiagnosisOrNotes() throws Exception {
        voidIt(admin, visit, "Wrong patient")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnosis").doesNotExist())
                .andExpect(jsonPath("$.notes").doesNotExist());
    }

    @Test
    void void_writesOneVOID_VISITRow() throws Exception {
        voidIt(admin, visit, "Wrong patient").andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM access_log WHERE patient_id = ? AND action = 'VOID_VISIT' AND user_id = ?",
                Integer.class, patient, admin.userId())).isEqualTo(1);
    }

    @Test
    void void_thenHistory_leavesTheVisitOut() throws Exception {
        voidIt(admin, visit, "Wrong patient").andExpect(status().isOk());
        visits.get(doctor.auth(), "/api/v1/patients/" + patient + "/visits")
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void void_ofAVisitWithoutCorrections_listsNoLiveCorrections() throws Exception {
        voidIt(admin, visit, "Wrong patient")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.live_correction_ids").isArray())
                .andExpect(jsonPath("$.live_correction_ids").isEmpty());
    }

    /**
     * Voiding an original leaves its corrections in the file (VIS-R8), so the response names every
     * correction still live, at any depth, for the admin to retire too. Ids only: no clinical text.
     */
    @Test
    void void_ofAnOriginal_listsItsCorrectionsStillLive_idsOnly() throws Exception {
        long first = amend(visit, "Influenza");
        long second = amend(first, "Influenza A");
        long retired = amend(visit, "Typo");
        voidIt(admin, retired, "Entered twice").andExpect(status().isOk());

        voidIt(admin, visit, "Wrong patient")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.live_correction_ids.length()").value(2))
                .andExpect(jsonPath("$.live_correction_ids[0]").value(first))
                .andExpect(jsonPath("$.live_correction_ids[1]").value(second))
                .andExpect(jsonPath("$.diagnosis").doesNotExist());
    }

    /** Nobody retires the visit they reported themselves (REV-6). */
    @Test
    void void_ofAVisitTheCallerReportedAsThePatient_is409_OWN_REPORT_andWritesNothing() throws Exception {
        Member self = adminWhoIsThePatient();
        report(visit);

        voidIt(self, visit, "I was not there")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OWN_REPORT"));

        assertThat(voids()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM visit_review_response WHERE facility_id = ?",
                Integer.class, clinic)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ? AND action = 'VOID_VISIT'",
                Integer.class, patient)).isZero();

        voidIt(admin, visit, "Wrong patient").andExpect(status().isOk());
        voidIt(self, visit, "Again")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_ALREADY_VOIDED"));
    }

    @Test
    void void_ofTheCallersOwnVisitNobodyReported_isAllowed() throws Exception {
        voidIt(adminWhoIsThePatient(), visit, "Wrong patient").andExpect(status().isOk());

        assertThat(voids()).isEqualTo(1);
    }

    private Member adminWhoIsThePatient() {
        Member member = staff.active(clinic, StaffType.ADMIN);
        long person = new PortalFixtures(mockMvc, mapper, jdbc).personOf(patient);
        jdbc.update("UPDATE app_user SET person_id = ? WHERE id = ?", person, member.userId());
        jdbc.update("UPDATE staff_role SET person_id = ? WHERE id = ?", person, member.grantId());
        return new Member(clinic, person, member.userId(), member.grantId(), StaffType.ADMIN);
    }

    private void report(long visitId) {
        long account = new PortalFixtures(mockMvc, mapper, jdbc)
                .activeAccount(doctor, patient, PortalFixtures.email(), "hash");
        jdbc.update("INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, created_by_account_id) "
                + "VALUES (?, ?, 'DISPUTED', 'I_DID_NOT_ATTEND', ?)", clinic, visitId, account);
    }

    private long amend(long target, String diagnosis) throws Exception {
        String json = visits.post(doctor.auth(), "/api/v1/visits/" + target + "/amend",
                        Map.of("diagnosis", diagnosis, "amendment_reason", "Fix"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(json).path("id").asLong();
    }

    private ResultActions voidIt(Member member, long visitId, String reason) throws Exception {
        return visits.post(member.auth(), "/api/v1/visits/" + visitId + "/void", Map.of("reason", reason));
    }

    private int race(CountDownLatch start, Member member, long visitId) throws Exception {
        start.await();
        return voidIt(member, visitId, "race").andReturn().getResponse().getStatus();
    }

    private int voids() {
        return jdbc.queryForObject("SELECT count(*) FROM voided_visit WHERE visit_id = ?", Integer.class, visit);
    }
}
