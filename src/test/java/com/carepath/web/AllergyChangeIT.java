package com.carepath.web;

import static com.carepath.support.AllergyFixtures.atOnce;
import static com.carepath.support.AllergyFixtures.substances;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** A doctor corrects or removes a line (ALG-3 to 6, 8 to 11). That their licence is checked is in DoctorGateIT. */
@AutoConfigureMockMvc
class AllergyChangeIT extends IntegrationTest {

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
    private AllergyFixtures allergies;
    private long clinic;
    private Member doctor;
    private Member nurse;
    private long patient;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        patient = patients.register(nurse.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
    }

    @Test
    void aCorrection_replacesTheLine() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Penicilin");
        Map<String, Object> before = row(line);
        jdbc.update("UPDATE app_user SET full_name = 'Mona Refaat' WHERE id = ?", doctor.userId());

        correct(doctor.auth(), line, " Penicillin ", "rash", " Spelling ").andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("LISTED"));

        JsonNode list = allergies.listed(nurse.auth(), patient);
        assertThat(substances(list)).containsExactly("Penicillin");
        JsonNode now = list.path("allergies").get(0);
        assertThat(now.path("id").asLong()).isNotEqualTo(line);
        assertThat(now.path("reaction").asString()).isEqualTo("rash");
        assertThat(now.path("recorded_as").asString()).isEqualTo("DOCTOR");
        assertThat(now.path("recorded_by").asString()).isEqualTo("Mona Refaat");
        assertThat(list.path("earlier")).hasSize(1);
        JsonNode old = list.path("earlier").get(0);
        assertThat(old.path("id").asLong()).isEqualTo(line);
        assertThat(old.path("substance").asString()).isEqualTo("Penicilin");
        assertThat(old.path("ending").asString()).isEqualTo("CORRECTED");
        assertThat(old.path("ended_by").asString()).isEqualTo("Mona Refaat");
        assertThat(old.path("ended_at").asString()).isNotBlank();
        assertThat(old.path("reason").asString()).isEqualTo("Spelling");
        assertThat(row(line)).isEqualTo(before);
        assertThat(allergies.logged(patient))
                .containsExactly("UPDATE_ALLERGIES", "UPDATE_ALLERGIES", "VIEW_ALLERGIES");
    }

    /** Review Focus 4. */
    @Test
    void onlyWhatHappensChanged_isSaved() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Penicillin");

        correct(doctor.auth(), line, "Penicillin", "Trouble breathing", "The mother told us").andExpect(status().isCreated())
                .andExpect(jsonPath("$.allergies.length()").value(1))
                .andExpect(jsonPath("$.allergies[0].reaction").value("Trouble breathing"));
    }

    @Test
    void intoAnotherListedAllergy_isRefused() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Peanut");
        allergies.added(nurse.auth(), patient, "Eggs");

        correct(doctor.auth(), line, "EGGS", null, "Wrong word").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_LISTED"));
        assertThat(substances(allergies.listed(doctor.auth(), patient))).containsExactly("Peanut", "Eggs");
    }

    @Test
    void aFullList_canStillBeCorrected() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Dust");
        jdbc.update("INSERT INTO allergy_entry (facility_id, patient_id, kind, substance, recorded_by, recorded_as) "
                + "SELECT ?, ?, 'ALLERGY', 'Food ' || n, ?, 'NURSE' FROM generate_series(1, 49) n", clinic, patient,
                nurse.userId());

        correct(doctor.auth(), line, "House dust", null, "More exact").andExpect(status().isCreated())
                .andExpect(jsonPath("$.allergies.length()").value(50));
    }

    @Test
    void aReasonIsNeeded() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Dust");

        for (String reason : new String[] {null, "", "   ", "a".repeat(1001)}) {
            correct(doctor.auth(), line, "Pollen", null, reason).andExpect(status().isBadRequest());
            remove(doctor.auth(), line, reason).andExpect(status().isBadRequest());
        }
        correct(doctor.auth(), line, " ", null, "Mistake").andExpect(status().isBadRequest());
        assertThat(substances(allergies.listed(doctor.auth(), patient))).containsExactly("Dust");
    }

    /** ALG-6. */
    @Test
    void removingTheLastOne_saysNotRecorded() throws Exception {
        allergies.noneKnown(nurse.auth(), patient).andExpect(status().isOk());
        long line = allergies.added(nurse.auth(), patient, "Dust");

        remove(doctor.auth(), line, " Tested: not allergic ").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NOT_RECORDED"))
                .andExpect(jsonPath("$.allergies.length()").value(0))
                .andExpect(jsonPath("$.none_known").doesNotExist())
                .andExpect(jsonPath("$.earlier[0].ending").value("REMOVED"))
                .andExpect(jsonPath("$.earlier[0].reason").value("Tested: not allergic"))
                .andExpect(jsonPath("$.earlier[1].ending").value("OUTDATED"));
        // Asked again, it counts again.
        allergies.noneKnown(nurse.auth(), patient).andExpect(jsonPath("$.state").value("NONE_KNOWN"));
    }

    @Test
    void noneKnown_canBeRemoved_butNotCorrected() throws Exception {
        long answer = allergies.read(allergies.noneKnown(nurse.auth(), patient), 200).path("none_known").path("id").asLong();

        correct(doctor.auth(), answer, "Dust", null, "She remembered").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ALLERGY_NOT_FOUND"));
        remove(doctor.auth(), answer, "Written in the wrong file").andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NOT_RECORDED"));
    }

    @Test
    void aNurse_aRevokedDoctor_andOthers_are403() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Dust");
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());

        for (RequestPostProcessor other : List.of(nurse.auth(), staff.active(clinic, StaffType.ADMIN).auth(),
                staff.active(clinic, StaffType.RECEPTIONIST).auth())) {
            correct(other, line, "Pollen", null, "Mistake").andExpect(status().isForbidden());
            remove(other, line, "Mistake").andExpect(status().isForbidden());
        }
        correct(doctor.auth(), line, "Pollen", null, "Mistake").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        remove(doctor.auth(), line, "Mistake").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        assertThat(ends()).isZero();
    }

    @Test
    void anotherClinicsLine_is404() throws Exception {
        long line = allergies.added(nurse.auth(), patient, "Dust");
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);

        for (long id : new long[] {line, 999_999_999L}) {
            correct(elsewhere.auth(), id, "Pollen", null, "Mistake").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ALLERGY_NOT_FOUND"));
            remove(elsewhere.auth(), id, "Mistake").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ALLERGY_NOT_FOUND"));
        }
        assertThat(ends()).isZero();
    }

    /** ALG-9, also in an emergency file that turned out to be theirs. */
    @Test
    void inTheirOwnFile_aDoctorCant() throws Exception {
        long own = allergies.ownFile(doctor);
        long emergency = patients.openWithoutId(nurse.auth(), Map.of("description", "Blue scarf"));
        long there = allergies.added(nurse.auth(), emergency, "Latex");
        link(staff.active(clinic, StaffType.DOCTOR), emergency, own);

        for (long line : new long[] {allergies.added(nurse.auth(), own, "Dust"), there}) {
            correct(doctor.auth(), line, "Pollen", null, "Mistake").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SELF_ALLERGY"));
            remove(doctor.auth(), line, "Mistake").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SELF_ALLERGY"));
        }
        assertThat(ends()).isZero();
    }

    /** ALG-5. */
    @Test
    void alreadyChanged_is409() throws Exception {
        long outdated = allergies.read(allergies.noneKnown(nurse.auth(), patient), 200).path("none_known").path("id").asLong();
        long corrected = allergies.added(nurse.auth(), patient, "Dust");
        long removed = allergies.added(nurse.auth(), patient, "Eggs");
        correct(doctor.auth(), corrected, "Pollen", null, "Mistake").andExpect(status().isCreated());
        remove(doctor.auth(), removed, "Mistake").andExpect(status().isOk());
        int rows = allergies.rows(patient);

        for (long line : new long[] {corrected, removed}) {
            correct(doctor.auth(), line, "Milk", null, "Again").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ALLERGY_CHANGED"));
        }
        for (long line : new long[] {corrected, removed, outdated}) {
            remove(doctor.auth(), line, "Again").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ALLERGY_CHANGED"));
        }
        assertThat(allergies.rows(patient)).isEqualTo(rows);
        assertThat(ends()).isEqualTo(2);
    }

    @Test
    void twoAtOnce_oneWins() throws Exception {
        Member other = staff.active(clinic, StaffType.DOCTOR);
        for (int round = 1; round <= 20; round++) {
            long line = allergies.added(nurse.auth(), patient, "Food " + round);
            String substance = "Drink " + round;
            List<Integer> answers = atOnce(() -> correct(doctor.auth(), line, substance, null, "Mistake"),
                    () -> remove(other.auth(), line, "Mistake"));

            assertThat(answers).as("round " + round).isIn(List.of(201, 409), List.of(409, 200));
            assertThat(ends()).as("round " + round).isEqualTo(round);
        }
    }

    /** ALG-8. */
    @Test
    void aLineFromAnEmergencyFile_isCorrectedInItsOwnFile() throws Exception {
        long emergency = patients.openWithoutId(nurse.auth(), Map.of("description", "Blue scarf"));
        long line = allergies.added(nurse.auth(), emergency, "Penicilin");
        link(doctor, emergency, patient);

        correct(doctor.auth(), line, "Penicillin", null, "Spelling").andExpect(status().isCreated())
                .andExpect(jsonPath("$.allergies[0].from_file.id").value(emergency));
        assertThat(allergies.logged(patient)).containsExactly("UPDATE_ALLERGIES");
        assertThat(allergies.logged(emergency)).containsExactly("UPDATE_ALLERGIES", "UPDATE_ALLERGIES");
        allergies.post(doctor.auth(), "/api/v1/patients/" + emergency + "/unlink", Map.of()).andExpect(status().isOk());

        assertThat(substances(allergies.listed(nurse.auth(), emergency))).containsExactly("Penicillin");
        assertThat(allergies.listed(nurse.auth(), patient).path("state").asString()).isEqualTo("NOT_RECORDED");
    }

    private ResultActions correct(RequestPostProcessor by, long line, String substance, String reaction, String reason)
            throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("substance", substance);
        body.put("reaction", reaction);
        body.put("reason", reason);
        return allergies.post(by, "/api/v1/allergies/" + line + "/correct", body);
    }

    private ResultActions remove(RequestPostProcessor by, long line, String reason) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("reason", reason);
        return allergies.post(by, "/api/v1/allergies/" + line + "/remove", body);
    }

    private void link(Member by, long file, long to) throws Exception {
        allergies.post(by.auth(), "/api/v1/patients/" + file + "/link", Map.of("main_patient_id", to))
                .andExpect(status().isOk());
    }

    private Map<String, Object> row(long line) {
        return jdbc.queryForMap("SELECT * FROM allergy_entry WHERE id = ?", line);
    }

    private int ends() {
        return jdbc.queryForObject("SELECT count(*) FROM allergy_entry_end WHERE facility_id = ?", Integer.class, clinic);
    }
}
