package com.carepath.web;

import static com.carepath.support.AllergyFixtures.atOnce;
import static com.carepath.support.AllergyFixtures.substances;
import static com.carepath.support.TestAuthentication.staff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Reading a patient's allergies, adding one, and "no known allergies" (ALG-1, 2, 6, 7, 9 to 11). */
@AutoConfigureMockMvc
class AllergyIT extends IntegrationTest {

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
    private AllergyFixtures allergies;
    private long clinic;
    private Member doctor;
    private Member nurse;
    private long patient;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        allergies = new AllergyFixtures(mockMvc, mapper, jdbc);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        patient = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher).insert(clinic, 1, "Mona Ali", "01001234567", "F");
        // The clinic's counter: a file that came through the desk leaves one, and changes lock it.
        jdbc.update("INSERT INTO patient_file_counter (facility_id, last_file_no) VALUES (?, 1)", clinic);
    }

    @Test
    void aNewFile_saysNotRecorded() throws Exception {
        JsonNode list = allergies.listed(nurse.auth(), patient);

        assertThat(list.path("state").asString()).isEqualTo("NOT_RECORDED");
        assertThat(list.path("allergies")).isEmpty();
        assertThat(list.path("earlier")).isEmpty();
        assertThat(list.has("none_known")).isFalse();
    }

    @Test
    void aNurseAdds_andADoctorReadsWhoAndWhen() throws Exception {
        jdbc.update("UPDATE app_user SET full_name = 'Hoda Samir' WHERE id = ?", nurse.userId());

        allergies.add(nurse.auth(), patient, "  Penicillin ", " rash ").andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("LISTED"));
        allergies.add(doctor.auth(), patient, "فول سوداني", "  ").andExpect(status().isCreated());

        JsonNode list = allergies.listed(doctor.auth(), patient);
        assertThat(substances(list)).containsExactly("Penicillin", "فول سوداني");
        JsonNode first = list.path("allergies").get(0);
        assertThat(first.path("reaction").asString()).isEqualTo("rash");
        assertThat(first.path("recorded_by").asString()).isEqualTo("Hoda Samir");
        assertThat(first.path("recorded_as").asString()).isEqualTo("NURSE");
        assertThat(first.path("recorded_at").asString()).isNotBlank();
        assertThat(first.has("from_file")).isFalse();
        assertThat(list.path("allergies").get(1).has("reaction")).isFalse();
        assertThat(list.path("allergies").get(1).path("recorded_as").asString()).isEqualTo("DOCTOR");
    }

    @Test
    void someoneWhoIsBoth_writesAsADoctor() throws Exception {
        staff.grant(nurse, StaffType.DOCTOR, "ACTIVE");
        allergies.add(staff(nurse.userId(), nurse.personId(), clinic, StaffType.NURSE, StaffType.DOCTOR), patient,
                "Dust", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.allergies[0].recorded_as").value("DOCTOR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEPTIONIST", "ADMIN"})
    void receptionAndAdministrators_are403(StaffType type) throws Exception {
        RequestPostProcessor other = staff.active(clinic, type).auth();

        for (ResultActions answer : everyCall(other, patient)) {
            answer.andExpect(status().isForbidden());
        }
        assertThat(allergies.rows(patient)).isZero();
        assertThat(allergies.logged(patient)).isEmpty();
    }

    /** ALG-2: an allergy left out does more harm than one too many. */
    @Test
    void anUncheckedDoctor_readsAndAdds() throws Exception {
        Member unchecked = staff.uncheckedDoctor(clinic);

        allergies.add(unchecked.auth(), patient, "Latex", null).andExpect(status().isCreated());
        assertThat(substances(allergies.listed(unchecked.auth(), patient))).containsExactly("Latex");
    }

    /** The token still says nurse. */
    @Test
    void aRevokedNurse_is403() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", nurse.grantId());

        for (ResultActions answer : everyCall(nurse.auth(), patient)) {
            answer.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CARE_GRANT_REQUIRED"));
        }
        assertThat(allergies.rows(patient)).isZero();
        assertThat(allergies.logged(patient)).isEmpty();
    }

    @Test
    void anotherClinicsPatient_is404() throws Exception {
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);

        for (long file : new long[] {patient, 999_999_999L}) {
            for (ResultActions answer : everyCall(elsewhere.auth(), file)) {
                answer.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
            }
        }
        assertThat(allergies.rows(patient)).isZero();
        assertThat(allergies.logged(patient)).isEmpty();
    }

    /** ALG-9, as VIS-R5. */
    @Test
    void inTheirOwnFile_nobodyWrites() throws Exception {
        for (Member member : List.of(doctor, nurse)) {
            long own = allergies.ownFile(member);
            allergies.add(member.auth(), own, "Penicillin", null).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SELF_ALLERGY"));
            allergies.noneKnown(member.auth(), own).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SELF_ALLERGY"));
            allergies.list(member.auth(), own).andExpect(status().isOk());
            assertThat(allergies.rows(own)).isZero();
        }
    }

    /** Review Focus 3. */
    @Test
    void theSameAllergy_isListedOnce() throws Exception {
        allergies.added(doctor.auth(), patient, "Penicillin");
        allergies.added(doctor.auth(), patient, "بنسلين");

        for (String again : List.of("Penicillin", "  PENICILLIN ", "penicillin", "بِنسلين")) {
            allergies.add(nurse.auth(), patient, again, "rash").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ALLERGY_LISTED"));
        }
        allergies.add(nurse.auth(), patient, "Penicillin V", null).andExpect(status().isCreated());
        assertThat(allergies.rows(patient)).isEqualTo(3);
    }

    @Test
    void noneKnown_isRefusedWhileAnAllergyStands() throws Exception {
        allergies.added(nurse.auth(), patient, "Eggs");

        allergies.noneKnown(doctor.auth(), patient).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_STANDS"));
        assertThat(allergies.rows(patient)).isEqualTo(1);
    }

    @Test
    void noneKnown_twice_writesOneRow() throws Exception {
        allergies.noneKnown(nurse.auth(), patient).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NONE_KNOWN"))
                .andExpect(jsonPath("$.none_known.recorded_as").value("NURSE"))
                .andExpect(jsonPath("$.none_known.substance").doesNotExist());
        allergies.noneKnown(doctor.auth(), patient).andExpect(status().isOk())
                .andExpect(jsonPath("$.none_known.recorded_as").value("NURSE"));

        assertThat(allergies.rows(patient)).isEqualTo(1);
        // The second one changed nothing: it only read the list.
        assertThat(allergies.logged(patient)).containsExactly("UPDATE_ALLERGIES", "VIEW_ALLERGIES");
    }

    @Test
    void anAllergy_outdatesNoneKnown() throws Exception {
        allergies.noneKnown(nurse.auth(), patient).andExpect(status().isOk());
        allergies.added(doctor.auth(), patient, "Eggs");

        JsonNode list = allergies.listed(doctor.auth(), patient);
        assertThat(list.path("state").asString()).isEqualTo("LISTED");
        assertThat(list.has("none_known")).isFalse();
        JsonNode earlier = list.path("earlier").get(0);
        assertThat(earlier.path("kind").asString()).isEqualTo("NONE_KNOWN");
        assertThat(earlier.path("ending").asString()).isEqualTo("OUTDATED");
        assertThat(earlier.has("ended_by")).isFalse();
    }

    @Test
    void theFiftyFirst_isRefused() throws Exception {
        jdbc.update("INSERT INTO allergy_entry (facility_id, patient_id, kind, substance, recorded_by, recorded_as) "
                + "SELECT ?, ?, 'ALLERGY', 'Food ' || n, ?, 'NURSE' FROM generate_series(1, 49) n", clinic, patient,
                nurse.userId());

        allergies.add(nurse.auth(), patient, "Dust", null).andExpect(status().isCreated());
        allergies.add(nurse.auth(), patient, "Pollen", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLERGY_LIMIT"));
        assertThat(allergies.rows(patient)).isEqualTo(50);
    }

    @Test
    void onlyTheNewestHundredEarlierEntries_areSent() throws Exception {
        jdbc.update("INSERT INTO allergy_entry (facility_id, patient_id, kind, recorded_by, recorded_as) "
                + "SELECT ?, ?, 'NONE_KNOWN', ?, 'NURSE' FROM generate_series(1, 103)", clinic, patient, nurse.userId());
        Long newest = jdbc.queryForObject("SELECT max(id) FROM allergy_entry WHERE patient_id = ?", Long.class, patient);

        JsonNode list = allergies.listed(nurse.auth(), patient);
        assertThat(list.path("none_known").path("id").asLong()).isEqualTo(newest);
        assertThat(list.path("earlier")).hasSize(100);
        assertThat(list.path("earlier_total").asInt()).isEqualTo(102);
        assertThat(list.path("earlier").get(0).path("id").asLong()).isEqualTo(newest - 1);
    }

    @Test
    void blankOrTooLong_is400() throws Exception {
        for (String substance : new String[] {null, "", "   ", "a".repeat(201)}) {
            allergies.add(nurse.auth(), patient, substance, null).andExpect(status().isBadRequest());
        }
        allergies.add(nurse.auth(), patient, "Dust", "a".repeat(501)).andExpect(status().isBadRequest());
        assertThat(allergies.rows(patient)).isZero();
        allergies.add(nurse.auth(), patient, "ح".repeat(200), "ح".repeat(500)).andExpect(status().isCreated());
    }

    @Test
    void twoAtOnce_leaveOneLine_andNeverNoneBesideAnAllergy() throws Exception {
        for (int round = 0; round < 20; round++) {
            String substance = "Food " + round;
            assertThat(atOnce(() -> allergies.add(doctor.auth(), patient, substance, null),
                    () -> allergies.add(nurse.auth(), patient, substance.toUpperCase(), null)))
                    .as("round " + round).containsExactlyInAnyOrder(201, 409);
        }
        for (int round = 0; round < 20; round++) {
            long file = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                    .insert(clinic, 100 + round, "Omar Ali", "01001234567", "M");
            List<Integer> answers = atOnce(() -> allergies.add(doctor.auth(), file, "Dust", null),
                    () -> allergies.noneKnown(nurse.auth(), file));
            assertThat(answers.get(0)).as("round " + round).isEqualTo(201);
            assertThat(answers.get(1)).as("round " + round).isIn(200, 409);
            assertThat(allergies.listed(doctor.auth(), file).path("state").asString()).isEqualTo("LISTED");
        }
    }

    /** ALG-11: an administrator who reads the log doesn't learn whether the patient has one. */
    @Test
    void eachReadAndChange_isLogged() throws Exception {
        allergies.listed(nurse.auth(), patient);
        allergies.noneKnown(nurse.auth(), patient);
        allergies.add(doctor.auth(), patient, "Dust", null);
        allergies.add(doctor.auth(), patient, "Dust", null).andExpect(status().isConflict());

        assertThat(allergies.logged(patient)).containsExactly("VIEW_ALLERGIES", "UPDATE_ALLERGIES", "UPDATE_ALLERGIES");
        assertThat(jdbc.queryForList("SELECT DISTINCT user_id FROM access_log WHERE patient_id = ?", Long.class, patient))
                .containsExactlyInAnyOrder(nurse.userId(), doctor.userId());
    }

    private List<ResultActions> everyCall(RequestPostProcessor by, long file) throws Exception {
        return List.of(allergies.list(by, file), allergies.add(by, file, "Penicillin", null),
                allergies.noneKnown(by, file));
    }
}
