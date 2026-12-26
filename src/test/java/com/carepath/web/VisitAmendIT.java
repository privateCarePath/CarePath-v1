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
import com.carepath.support.PatientFixtures;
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

/** Correcting a visit: a new row, the original untouched (VIS-R5, R7). */
@AutoConfigureMockMvc
class VisitAmendIT extends IntegrationTest {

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
    private long original;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        patient = patients.register(desk.auth(), PatientFixtures.nationalId(1970), "Mona Ali", "01001234567");
        Map<String, Object> body = new HashMap<>();
        body.put("diagnosis", "Flu");
        body.put("notes", "Rest");
        body.put("visit_datetime", "2026-12-01T09:00:00+02:00");
        body.put("patient_visible", false);
        String json = visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits", body)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        original = mapper.readTree(json).path("id").asLong();
    }

    @Test
    void amend_appendsANewRow_andLeavesTheOriginalByteIdentical() throws Exception {
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM visit WHERE id = ?", original);

        amend(doctor, original, correction("Flu B", null, "Lab result came back"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amends_visit_id").value(original))
                .andExpect(jsonPath("$.amendment_reason").value("Lab result came back"))
                .andExpect(jsonPath("$.diagnosis").value("Flu B"))
                .andExpect(jsonPath("$.patient_id").value(patient))
                .andExpect(jsonPath("$.amendments").isEmpty());

        assertThat(jdbc.queryForMap("SELECT * FROM visit WHERE id = ?", original)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM visit WHERE patient_id = ?", Integer.class, patient))
                .isEqualTo(2);
    }

    @Test
    void amend_inheritsTheOriginalsDatetimeAndVisibility() throws Exception {
        String json = amend(doctor, original, correction("Flu B", null, "Lab"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.patient_visible").value(false))
                .andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(json).path("id").asLong();
        assertThat(jdbc.queryForObject(
                "SELECT a.visit_datetime = o.visit_datetime FROM visit a, visit o WHERE a.id = ? AND o.id = ?",
                Boolean.class, id, original)).isTrue();
    }

    @Test
    void amend_byAnotherDoctorOfTheClinic_isAttributedToThem() throws Exception {
        Member colleague = staff.active(clinic, StaffType.DOCTOR);
        amend(colleague, original, correction("Flu B", null, "Second opinion"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.doctor_id").value(colleague.userId()));
    }

    @Test
    void amend_withoutAReason_is400() throws Exception {
        amend(doctor, original, correction("Flu B", null, "   ")).andExpect(status().isBadRequest());
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void amend_reasonOver1000_is400() throws Exception {
        amend(doctor, original, correction("Flu B", null, "x".repeat(1001))).andExpect(status().isBadRequest());
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void amend_empty_is400_VISIT_EMPTY() throws Exception {
        amend(doctor, original, correction(" ", null, "Typo"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VISIT_EMPTY"));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void amend_ofAVoidedVisit_is409_VISIT_VOIDED_andWritesNothing() throws Exception {
        jdbc.update("INSERT INTO voided_visit (facility_id, visit_id, voided_by, reason) VALUES (?, ?, ?, 'Wrong')",
                clinic, original, doctor.userId());
        amend(doctor, original, correction("Flu B", null, "Lab"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_VOIDED"));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void amend_aboutTheDoctorsOwnPerson_is409_SELF_VISIT() throws Exception {
        Member colleague = staff.active(clinic, StaffType.DOCTOR);
        long self = jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name,
                                     normalized_full_name, phone)
                VALUES (?, ?, 901, 'PASSPORT', 'P9010001', 'Staff Person', 'staff person', '01001234567')
                RETURNING id""", Long.class, clinic, colleague.personId());
        long aboutColleague = visits.record(doctor.auth(), self, "Migraine");

        amend(colleague, aboutColleague, correction("Cluster headache", null, "Better description"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SELF_VISIT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM visit WHERE patient_id = ?", Integer.class, self))
                .isEqualTo(1);
    }

    @Test
    void amend_ofAnotherClinicsVisit_is404() throws Exception {
        Member otherDoctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        amend(otherDoctor, original, correction("Flu B", null, "Lab"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void amend_byAReceptionist_is403() throws Exception {
        amend(staff.active(clinic, StaffType.RECEPTIONIST), original, correction("Flu B", null, "Lab"))
                .andExpect(status().isForbidden());
    }

    @Test
    void amend_writesOneAMEND_VISITRow() throws Exception {
        amend(doctor, original, correction("Flu B", null, "Lab")).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM access_log WHERE patient_id = ? AND action = 'AMEND_VISIT'",
                Integer.class, patient)).isEqualTo(1);
    }

    @Test
    void amend_thenHistory_showsTheCorrectionUnderTheOriginal() throws Exception {
        amend(doctor, original, correction("Flu B", null, "Lab")).andExpect(status().isCreated());
        visits.get(doctor.auth(), "/api/v1/patients/" + patient + "/visits")
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(original))
                .andExpect(jsonPath("$[0].amendments[0].diagnosis").value("Flu B"))
                .andExpect(jsonPath("$[0].amendments[0].amendment_reason").value("Lab"));
    }

    private ResultActions amend(Member member, long visitId, Map<String, Object> body) throws Exception {
        return visits.post(member.auth(), "/api/v1/visits/" + visitId + "/amend", body);
    }

    private static Map<String, Object> correction(String diagnosis, String notes, String reason) {
        Map<String, Object> body = new HashMap<>();
        body.put("diagnosis", diagnosis);
        body.put("notes", notes);
        body.put("amendment_reason", reason);
        return body;
    }

    private int rows() {
        return jdbc.queryForObject("SELECT count(*) FROM visit WHERE patient_id = ?", Integer.class, patient);
    }
}
