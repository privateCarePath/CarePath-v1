package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.repository.VisitRepository;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.carepath.tenant.TenantScope;
import com.carepath.visit.Visit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Recording a visit (VIS-R1, R3–R6; D3 needs no visit-side check, see VisitService). */
@AutoConfigureMockMvc
class VisitRecordIT extends IntegrationTest {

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
    VisitRepository visitRows;
    @Autowired
    PlatformTransactionManager txManager;

    private StaffFixtures staff;
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member desk;
    private long patient;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        patient = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
    }

    @Test
    void record_returns201_stampsDoctorAndSnapshotsSpecialty() throws Exception {
        String json = record(doctor, body("Flu", "Rest and fluids"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.patient_id").value(patient))
                .andExpect(jsonPath("$.doctor_id").value(doctor.userId()))
                .andExpect(jsonPath("$.doctor_name").value("Staff Person"))
                .andExpect(jsonPath("$.doctor_specialty").value("General Practice"))
                .andExpect(jsonPath("$.diagnosis").value("Flu"))
                .andExpect(jsonPath("$.notes").value("Rest and fluids"))
                .andExpect(jsonPath("$.amends_visit_id").doesNotExist())
                .andExpect(jsonPath("$.amendments").isEmpty())
                .andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(json).path("id").asLong();

        jdbc.update("UPDATE staff_role SET specialty = 'Changed' WHERE id = ?", doctor.grantId());

        assertThat(jdbc.queryForObject("SELECT doctor_specialty_snapshot FROM visit WHERE id = ?", String.class, id))
                .isEqualTo("General Practice");
        assertThat(jdbc.queryForObject("SELECT facility_id FROM visit WHERE id = ?", Long.class, id))
                .isEqualTo(clinic);
    }

    @Test
    void record_takesTheDepartmentFromTheDoctor() throws Exception {
        long department = jdbc.queryForObject(
                "INSERT INTO department (facility_id, name) VALUES (?, 'Internal Medicine') RETURNING id",
                Long.class, clinic);
        jdbc.update("UPDATE app_user SET department_id = ? WHERE id = ?", department, doctor.userId());

        record(doctor, body("Flu", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.department_id").value(department))
                .andExpect(jsonPath("$.department_name").value("Internal Medicine"));
    }

    @Test
    void record_withNoDatetime_defaultsToNow() throws Exception {
        String json = record(doctor, body("Flu", null)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        OffsetDateTime at = OffsetDateTime.parse(mapper.readTree(json).path("visit_datetime").asText());
        assertThat(Duration.between(at, OffsetDateTime.now()).abs()).isLessThan(Duration.ofMinutes(1));
    }

    @Test
    void record_keepsTheDatetimeGiven() throws Exception {
        Map<String, Object> body = body("Flu", null);
        body.put("visit_datetime", "2026-12-01T23:30:00+02:00");
        String json = record(doctor, body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(OffsetDateTime.parse(mapper.readTree(json).path("visit_datetime").asText()).toInstant())
                .isEqualTo(OffsetDateTime.parse("2026-12-01T23:30:00+02:00").toInstant());
    }

    @Test
    void record_withNoVisibility_isPatientVisible() throws Exception {
        record(doctor, body("Flu", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.patient_visible").value(true));
    }

    @Test
    void record_hiddenFromPatient_storesFalse() throws Exception {
        Map<String, Object> body = body("Flu", null);
        body.put("patient_visible", false);
        String json = record(doctor, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.patient_visible").value(false))
                .andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(json).path("id").asLong();
        assertThat(jdbc.queryForObject("SELECT patient_visible FROM visit WHERE id = ?", Boolean.class, id))
                .isFalse();
    }

    @Test
    void record_inTheFuture_is400_VISIT_IN_FUTURE() throws Exception {
        Map<String, Object> body = body("Flu", null);
        body.put("visit_datetime", OffsetDateTime.now().plusHours(1).toString());
        record(doctor, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VISIT_IN_FUTURE"));
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_aMinuteAhead_isAccepted() throws Exception {
        Map<String, Object> body = body("Flu", null);
        body.put("visit_datetime", OffsetDateTime.now().plusMinutes(1).toString());
        record(doctor, body).andExpect(status().isCreated());
    }

    @Test
    void record_empty_is400_VISIT_EMPTY() throws Exception {
        record(doctor, body("   ", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VISIT_EMPTY"));
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_trimsDiagnosisAndNotes() throws Exception {
        record(doctor, body("  Flu  ", "   "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.diagnosis").value("Flu"))
                .andExpect(jsonPath("$.notes").doesNotExist());
    }

    @Test
    void record_diagnosisOver2000_is400() throws Exception {
        record(doctor, body("x".repeat(2001), null)).andExpect(status().isBadRequest());
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_diagnosisOf2000_isAccepted() throws Exception {
        record(doctor, body("x".repeat(2000), null)).andExpect(status().isCreated());
    }

    @Test
    void record_notesOver10000_is400() throws Exception {
        record(doctor, body("Flu", "x".repeat(10001))).andExpect(status().isBadRequest());
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_forAnotherClinicsPatient_is404_andWritesNothing() throws Exception {
        long otherClinic = staff.verifiedClinic();
        Member otherDoctor = staff.active(otherClinic, StaffType.DOCTOR);
        record(otherDoctor, body("Flu", null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_forAnUnknownPatient_is404() throws Exception {
        visits.post(doctor.auth(), "/api/v1/patients/999999999/visits", body("Flu", null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
    }

    @Test
    void record_aboutTheDoctorsOwnPerson_is409_SELF_VISIT() throws Exception {
        long self = jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name,
                                     normalized_full_name, phone)
                VALUES (?, ?, 900, 'PASSPORT', 'P9000001', 'Staff Person', 'staff person', '01001234567')
                RETURNING id""", Long.class, clinic, doctor.personId());
        visits.post(doctor.auth(), "/api/v1/patients/" + self + "/visits", body("Flu", null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SELF_VISIT"));
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_byAReceptionist_is403() throws Exception {
        record(desk, body("Flu", null)).andExpect(status().isForbidden());
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_byAnAdmin_is403() throws Exception {
        record(staff.active(clinic, StaffType.ADMIN), body("Flu", null)).andExpect(status().isForbidden());
    }

    @Test
    void record_afterTheDoctorGrantIsRevoked_is403_DOCTOR_GRANT_REQUIRED() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'Left the clinic' WHERE id = ?",
                doctor.grantId());
        record(doctor, body("Flu", null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        assertThat(visitCount()).isZero();
    }

    @Test
    void record_writesOneAccessLogRow_CREATE_VISIT() throws Exception {
        record(doctor, body("Flu", null)).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM access_log WHERE patient_id = ? AND action = 'CREATE_VISIT' AND user_id = ?",
                Integer.class, patient, doctor.userId())).isEqualTo(1);
    }

    @Test
    void managedVisit_mutatedAndFlushed_emitsNoUpdate() throws Exception {
        long id = visits.record(doctor.auth(), patient, "Flu");
        try (TenantScope ignored = TenantScope.bind(clinic)) {
            new TransactionTemplate(txManager).executeWithoutResult(status -> {
                Visit visit = visitRows.findById(id).orElseThrow();
                visit.setDiagnosis("Rewritten");
                visitRows.flush();
            });
        }
        assertThat(jdbc.queryForObject("SELECT diagnosis FROM visit WHERE id = ?", String.class, id))
                .isEqualTo("Flu");
    }

    private ResultActions record(Member member, Map<String, Object> body) throws Exception {
        return visits.post(member.auth(), "/api/v1/patients/" + patient + "/visits", body);
    }

    private static Map<String, Object> body(String diagnosis, String notes) {
        Map<String, Object> body = new HashMap<>();
        body.put("diagnosis", diagnosis);
        body.put("notes", notes);
        return body;
    }

    private int visitCount() {
        return jdbc.queryForObject("SELECT count(*) FROM visit WHERE patient_id = ?", Integer.class, patient);
    }
}
