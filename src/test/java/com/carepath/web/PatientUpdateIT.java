package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class PatientUpdateIT extends IntegrationTest {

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
    private long clinic;
    private Member desk;
    private String nationalId;
    private long patient;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        clinic = staff.verifiedClinic();
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        nationalId = PatientFixtures.nationalId(1979);
        patient = patients.register(desk.auth(), nationalId, "Mona Ali", "01001234567");
    }

    @Test
    void update_changesDetails_andWritesARow() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("phone", "0111 222 3333");
        body.put("address", "  12   Nile St ");
        body.put("occupation", "Teacher");
        body.put("marital_status", "MARRIED");
        body.put("blood_type", "O+");
        body.put("emergency_contact_name", "Omar Ali");
        body.put("emergency_contact_phone", "01009998888");
        body.put("emergency_contact_relation", "Brother");

        update(patient, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("01112223333"))
                .andExpect(jsonPath("$.address").value("12 Nile St"))
                .andExpect(jsonPath("$.occupation").value("Teacher"))
                .andExpect(jsonPath("$.marital_status").value("MARRIED"))
                .andExpect(jsonPath("$.blood_type").value("O+"))
                .andExpect(jsonPath("$.emergency_contact_relation").value("Brother"))
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.birth_date").exists());

        assertThat(actions()).containsExactly("REGISTER_PATIENT", "UPDATE_PATIENT");
    }

    @Test
    void update_nullLeavesAField_blankClearsIt() throws Exception {
        update(patient, Map.of("occupation", "Teacher", "address", "Old address")).andExpect(status().isOk());

        update(patient, Map.of("address", "  ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.address").doesNotExist())
                .andExpect(jsonPath("$.occupation").value("Teacher"));
    }

    @Test
    void update_requiredFieldsCannotBeCleared() throws Exception {
        update(patient, Map.of("full_name", " ")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.full_name").exists());
        update(patient, Map.of("phone", "")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.phone").exists());
        update(patient, Map.of("emergency_contact_name", "Omar ٠١٠٠١٢٣٤٥٦٧")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.emergency_contact_name").exists());
        update(patient, Map.of("blood_type", "Z+")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.blood_type").exists());
        assertThat(actions()).containsExactly("REGISTER_PATIENT");
    }

    @Test
    void update_changingIdentifierType_is400Immutable() throws Exception {
        update(patient, Map.of("identifier_type", "PASSPORT")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        update(patient, Map.of("national_id", PatientFixtures.nationalId(1978))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        update(patient, Map.of("passport_number", "AB12345")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        assertThat(actions()).containsExactly("REGISTER_PATIENT");
    }

    @Test
    void update_sameIdentifierType_isAccepted() throws Exception {
        update(patient, Map.of("identifier_type", "NATIONAL_ID", "occupation", "Nurse"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occupation").value("Nurse"));
    }

    /**
     * Review #7 finding B2: the same number is refused exactly like any other, so an edit
     * cannot be used to test guesses at a patient's national ID.
     */
    @Test
    void update_withTheSameNationalId_isRefusedLikeAnyOther() throws Exception {
        update(patient, Map.of("national_id", PatientFixtures.toArabicDigits(nationalId), "occupation", "Nurse"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        update(patient, Map.of("national_id", nationalId)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        assertThat(actions()).containsExactly("REGISTER_PATIENT");
    }

    @Test
    void update_nameChangeIsFoundByNewName() throws Exception {
        update(patient, Map.of("full_name", "Mona  Aly Hassan")).andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Mona Aly Hassan"));

        assertThat(jdbc.queryForObject("SELECT normalized_full_name FROM patient WHERE id = ?", String.class, patient))
                .isEqualTo(names.normalize("Mona Aly Hassan"));
        mockMvc.perform(get("/api/v1/patients/search").param("q", "aly hassan").param("phone", "01001234567")
                        .with(desk.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(patient));
    }

    @Test
    void update_ofAnotherClinicsPatient_is404() throws Exception {
        long otherClinic = staff.verifiedClinic();
        long theirs = patients.insert(otherClinic, 1, "Not Yours", "01001110010", "M");

        update(theirs, Map.of("occupation", "Spy")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT occupation FROM patient WHERE id = ?", String.class, theirs)).isNull();
    }

    @Test
    void update_unknownField_is400() throws Exception {
        update(patient, Map.of("birth_date", "1990-01-01")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_FIELD"));
        update(patient, Map.of("birth_governorate", "01")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_FIELD"));
    }

    @Test
    void update_byAdminOnly_is403() throws Exception {
        Member admin = staff.active(clinic, StaffType.ADMIN);
        mockMvc.perform(patch("/api/v1/patients/{id}", patient).with(admin.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"occupation\":\"X\"}"))
                .andExpect(status().isForbidden());
    }

    private ResultActions update(long id, Map<String, Object> body) throws Exception {
        return mockMvc.perform(patch("/api/v1/patients/{id}", id).with(desk.auth())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private List<String> actions() {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class,
                patient);
    }
}
