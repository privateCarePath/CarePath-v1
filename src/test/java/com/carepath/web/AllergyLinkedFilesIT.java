package com.carepath.web;

import static com.carepath.support.AllergyFixtures.substances;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** ALG-8: the patient's own file and the emergency files linked to it have one list. */
@AutoConfigureMockMvc
class AllergyLinkedFilesIT extends IntegrationTest {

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
    private Member doctor;
    private Member nurse;
    private long main;
    private long emergency;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        long clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        main = patients.register(nurse.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        emergency = patients.openWithoutId(nurse.auth(), Map.of("description", "Blue scarf"));
    }

    @Test
    void bothFilesShowOneList() throws Exception {
        allergies.added(nurse.auth(), emergency, "Penicillin");
        allergies.noneKnown(doctor.auth(), main).andExpect(status().isOk());
        link(emergency, main);
        allergies.added(doctor.auth(), main, "Dust");
        int mainRows = allergies.logged(main).size();
        int emergencyRows = allergies.logged(emergency).size();

        JsonNode list = allergies.listed(doctor.auth(), main);

        assertThat(list.path("state").asString()).isEqualTo("LISTED");
        assertThat(substances(list)).containsExactly("Penicillin", "Dust");
        assertThat(list.path("allergies").get(0).path("from_file"))
                .isEqualTo(mapper.valueToTree(Map.of("id", (int) emergency, "file_no", 2)));
        assertThat(list.path("allergies").get(1).has("from_file")).isFalse();
        assertThat(list.path("earlier").get(0).path("ending").asString()).isEqualTo("OUTDATED");
        assertThat(allergies.logged(main)).hasSize(mainRows + 1).endsWith("VIEW_ALLERGIES");
        assertThat(allergies.logged(emergency)).hasSize(emergencyRows + 1).endsWith("VIEW_ALLERGIES");

        assertThat(allergies.listed(nurse.auth(), emergency)).isEqualTo(list);
        assertThat(allergies.logged(main)).hasSize(mainRows + 2);
        assertThat(allergies.logged(emergency)).hasSize(emergencyRows + 2);
    }

    @Test
    void undoingTheLink_separatesThem() throws Exception {
        allergies.added(nurse.auth(), emergency, "Penicillin");
        allergies.noneKnown(doctor.auth(), main).andExpect(status().isOk());
        link(emergency, main);
        allergies.post(doctor.auth(), "/api/v1/patients/" + emergency + "/unlink", Map.of()).andExpect(status().isOk());

        assertThat(allergies.listed(nurse.auth(), main).path("state").asString()).isEqualTo("NONE_KNOWN");
        JsonNode own = allergies.listed(nurse.auth(), emergency);
        assertThat(substances(own)).containsExactly("Penicillin");
        assertThat(own.path("allergies").get(0).has("from_file")).isFalse();
    }

    @Test
    void aLinkedFile_takesNoNewLine() throws Exception {
        link(emergency, main);

        allergies.add(nurse.auth(), emergency, "Penicillin", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_FILE_LINKED"));
        allergies.noneKnown(nurse.auth(), emergency).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_FILE_LINKED"));
        assertThat(allergies.rows(emergency)).isZero();
    }

    @Test
    void theLimitAndTheDoubleCheck_countBothFiles() throws Exception {
        jdbc.update("INSERT INTO allergy_entry (facility_id, patient_id, kind, substance, recorded_by, recorded_as) "
                + "SELECT ?, ?, 'ALLERGY', 'Food ' || n, ?, 'NURSE' FROM generate_series(1, 49) n", nurse.facilityId(),
                emergency, nurse.userId());
        link(emergency, main);

        allergies.add(nurse.auth(), main, "food 7", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_LISTED"));
        allergies.noneKnown(nurse.auth(), main).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_STANDS"));
        allergies.add(nurse.auth(), main, "Dust", null).andExpect(status().isCreated());
        allergies.add(nurse.auth(), main, "Pollen", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_LIMIT"));
    }

    /** Both files may list the same allergy (ALG-8), so its twin doesn't make a correction a second listing. */
    @Test
    void theSameAllergyInBothFiles_canBeCorrectedInEach() throws Exception {
        long own = allergies.added(doctor.auth(), main, "Penicillin");
        long theirs = allergies.added(nurse.auth(), emergency, "penicillin");
        long dust = allergies.added(doctor.auth(), main, "Dust");
        link(emergency, main);

        for (long line : new long[] {own, theirs}) {
            allergies.post(doctor.auth(), "/api/v1/allergies/" + line + "/correct",
                            Map.of("substance", "Penicillin", "reaction", "Anaphylaxis", "reason", "They told us more"))
                    .andExpect(status().isCreated());
        }
        JsonNode list = allergies.listed(doctor.auth(), main);
        assertThat(list.path("allergies").valueStream().map(line -> line.path("reaction").asString("")))
                .containsExactlyInAnyOrder("Anaphylaxis", "Anaphylaxis", "");

        allergies.post(doctor.auth(), "/api/v1/allergies/" + dust + "/correct",
                        Map.of("substance", "PENICILLIN", "reason", "Wrong word"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLERGY_LISTED"));
    }

    @Test
    void aChange_isLoggedOnBothFiles() throws Exception {
        link(emergency, main);
        allergies.added(nurse.auth(), main, "Dust");

        assertThat(allergies.logged(main)).containsExactly("UPDATE_ALLERGIES");
        assertThat(allergies.logged(emergency)).containsExactly("UPDATE_ALLERGIES");
    }

    private void link(long file, long to) throws Exception {
        allergies.post(doctor.auth(), "/api/v1/patients/" + file + "/link", Map.of("main_patient_id", to))
                .andExpect(status().isOk());
    }
}
