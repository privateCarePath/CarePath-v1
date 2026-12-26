package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

/** A patient's visit history (VIS-R8 clinician side, VIS-R10, SEC-R5). */
@AutoConfigureMockMvc
class VisitHistoryIT extends IntegrationTest {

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
    private long clinic;
    private Member doctor;
    private long patient;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        patient = patients.register(desk.auth(), PatientFixtures.nationalId(1975), "Mona Ali", "01001234567");
    }

    @Test
    void history_isNewestFirst() throws Exception {
        recordAt("2026-11-01T09:00:00+02:00", "Old");
        recordAt("2026-12-01T09:00:00+02:00", "New");
        recordAt("2026-11-15T09:00:00+02:00", "Middle");

        history(doctor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].diagnosis").value("New"))
                .andExpect(jsonPath("$[1].diagnosis").value("Middle"))
                .andExpect(jsonPath("$[2].diagnosis").value("Old"));
    }

    @Test
    void history_namesTheDoctor() throws Exception {
        visits.record(doctor.auth(), patient, "Flu");
        history(doctor)
                .andExpect(jsonPath("$[0].doctor_name").value("Staff Person"))
                .andExpect(jsonPath("$[0].doctor_specialty").value("General Practice"));
    }

    @Test
    void history_nestsACorrectionUnderItsVisit() throws Exception {
        long original = visits.record(doctor.auth(), patient, "Flu");
        insertCorrection(original, "Flu B", "Lab result came back");

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(original))
                .andExpect(jsonPath("$[0].diagnosis").value("Flu"))
                .andExpect(jsonPath("$[0].amendments.length()").value(1))
                .andExpect(jsonPath("$[0].amendments[0].diagnosis").value("Flu B"))
                .andExpect(jsonPath("$[0].amendments[0].amendment_reason").value("Lab result came back"));
    }

    @Test
    void history_leavesOutAVoidedVisit() throws Exception {
        long kept = visits.record(doctor.auth(), patient, "Kept");
        long voided = visits.record(doctor.auth(), patient, "Voided");
        insertVoid(voided);

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(kept));
    }

    @Test
    void voidingAnOriginal_keepsItsCorrectionsVisible() throws Exception {
        long original = visits.record(doctor.auth(), patient, "Flu");
        long correction = insertCorrection(original, "Flu B", "Lab result came back");
        insertVoid(original);

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(correction))
                .andExpect(jsonPath("$[0].amends_visit_id").value(original))
                .andExpect(jsonPath("$[0].amendment_reason").value("Lab result came back"));
    }

    @Test
    void history_isEmptyForAPatientWithNoVisits() throws Exception {
        history(doctor).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void history_ofAnotherClinicsPatient_is404() throws Exception {
        visits.record(doctor.auth(), patient, "Flu");
        Member otherDoctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        history(otherDoctor)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
    }

    @Test
    void history_byANurse_is403() throws Exception {
        history(staff.active(clinic, StaffType.NURSE)).andExpect(status().isForbidden());
    }

    @Test
    void history_byAnAdmin_is403() throws Exception {
        history(staff.active(clinic, StaffType.ADMIN)).andExpect(status().isForbidden());
    }

    @Test
    void history_writesOneVIEW_VISIT_HISTORYRow_evenWhenEmpty() throws Exception {
        history(doctor).andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM access_log WHERE patient_id = ? AND action = 'VIEW_VISIT_HISTORY'",
                Integer.class, patient)).isEqualTo(1);
    }

    @Test
    void aReportedVisit_carriesItsReportAndAnswers() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        insertReview(visit, "DISPUTED", "OTHER", "Wrong dose");
        jdbc.update("UPDATE app_user SET full_name = 'Dr Hany' WHERE id = ?", doctor.userId());
        visits.post(doctor.auth(), "/api/v1/visits/" + visit + "/dispute/responses", Map.of("body", "We are checking"))
                .andExpect(status().isCreated());

        history(doctor)
                .andExpect(jsonPath("$[0].review.state").value("DISPUTED"))
                .andExpect(jsonPath("$[0].review.reason").value("OTHER"))
                .andExpect(jsonPath("$[0].review.detail").value("Wrong dose"))
                .andExpect(jsonPath("$[0].review.reviewed_at").exists())
                .andExpect(jsonPath("$[0].review.answers.length()").value(1))
                .andExpect(jsonPath("$[0].review.answers[0].id").isNumber())
                .andExpect(jsonPath("$[0].review.answers[0].kind").value("REPLY"))
                .andExpect(jsonPath("$[0].review.answers[0].body").value("We are checking"))
                .andExpect(jsonPath("$[0].review.answers[0].author_name").value("Dr Hany"))
                .andExpect(jsonPath("$[0].review.answers[0].created_at").exists())
                .andExpect(jsonPath("$[0].voided").doesNotExist());
    }

    @Test
    void aConfirmedVisit_saysSo() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        long correction = insertCorrection(visit, "Flu B", "Lab result came back");
        insertReview(correction, "CONFIRMED", null, null);

        history(doctor)
                .andExpect(jsonPath("$[0].review").doesNotExist())
                .andExpect(jsonPath("$[0].voided").doesNotExist())
                .andExpect(jsonPath("$[0].amendments[0].review.state").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].amendments[0].review.reason").doesNotExist())
                .andExpect(jsonPath("$[0].amendments[0].review.answers.length()").value(0));
    }

    @Test
    void aVoidedAndReportedVisit_staysWithBothMarkers() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        insertReview(visit, "DISPUTED", "I_DID_NOT_ATTEND", null);
        insertVoid(visit);

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(visit))
                .andExpect(jsonPath("$[0].diagnosis").value("Flu"))
                .andExpect(jsonPath("$[0].review.state").value("DISPUTED"))
                .andExpect(jsonPath("$[0].voided.reason").value("Wrong patient"))
                .andExpect(jsonPath("$[0].voided.voided_at").exists());
    }

    @Test
    void aVoidedAndReportedCorrection_staysUnderItsOriginal() throws Exception {
        long original = visits.record(doctor.auth(), patient, "Flu");
        long correction = insertCorrection(original, "Flu B", "Lab result came back");
        insertReview(correction, "DISPUTED", "NOT_THIS_DOCTOR", null);
        insertVoid(correction);

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].voided").doesNotExist())
                .andExpect(jsonPath("$[0].amendments.length()").value(1))
                .andExpect(jsonPath("$[0].amendments[0].id").value(correction))
                .andExpect(jsonPath("$[0].amendments[0].review.reason").value("NOT_THIS_DOCTOR"))
                .andExpect(jsonPath("$[0].amendments[0].voided.reason").value("Wrong patient"));
    }

    @Test
    void aCorrectionOfAVoidedAndReportedVisit_staysUnderIt() throws Exception {
        long original = visits.record(doctor.auth(), patient, "Flu");
        long correction = insertCorrection(original, "Flu B", "Lab result came back");
        insertReview(original, "DISPUTED", "I_DID_NOT_ATTEND", null);
        insertVoid(original);

        history(doctor)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(original))
                .andExpect(jsonPath("$[0].voided.reason").value("Wrong patient"))
                .andExpect(jsonPath("$[0].amendments[0].id").value(correction))
                .andExpect(jsonPath("$[0].amendments[0].voided").doesNotExist());
    }

    @Test
    void aConfirmedAndVoidedVisit_staysOut() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        insertReview(visit, "CONFIRMED", null, null);
        insertVoid(visit);

        history(doctor).andExpect(jsonPath("$.length()").value(0));
    }

    private void insertReview(long visit, String state, String reason, String detail) {
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        List<Long> accounts = jdbc.queryForList("SELECT id FROM patient_account WHERE person_id = ?", Long.class,
                portal.personOf(patient));
        long account = accounts.isEmpty()
                ? portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash") : accounts.getFirst();
        jdbc.update("INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, dispute_detail, "
                + "created_by_account_id) VALUES (?, ?, ?, ?, ?, ?)", clinic, visit, state, reason, detail, account);
    }

    private org.springframework.test.web.servlet.ResultActions history(Member member) throws Exception {
        return visits.get(member.auth(), "/api/v1/patients/" + patient + "/visits");
    }

    private void recordAt(String at, String diagnosis) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("visit_datetime", at);
        body.put("diagnosis", diagnosis);
        visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits", body).andExpect(status().isCreated());
    }

    private long insertCorrection(long original, String diagnosis, String reason) {
        return jdbc.queryForObject("""
                INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis, amends_visit_id,
                                   amendment_reason)
                SELECT facility_id, patient_id, doctor_id, visit_datetime, ?, id, ? FROM visit WHERE id = ?
                RETURNING id""", Long.class, diagnosis, reason, original);
    }

    private void insertVoid(long visit) {
        jdbc.update("INSERT INTO voided_visit (facility_id, visit_id, voided_by, reason) VALUES (?, ?, ?, 'Wrong patient')",
                clinic, visit, doctor.userId());
    }
}
