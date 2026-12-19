package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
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
