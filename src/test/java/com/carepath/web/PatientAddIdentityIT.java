package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.carepath.patient.Patient;
import com.carepath.repository.PatientRepository;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.carepath.tenant.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Adding the ID to a file that was opened without one (EMG-3, 4, 5, 7, 8). */
@AutoConfigureMockMvc
class PatientAddIdentityIT extends IntegrationTest {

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
    PatientRepository patientRows;
    @Autowired
    PlatformTransactionManager transactions;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member nurse;
    private Member desk;
    private String nationalId;
    private long file;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        nationalId = PatientFixtures.nationalId(1980);
        file = patients.openWithoutId(nurse.auth(), Map.of("description", "blue jacket", "gender", "F"));
    }

    @Test
    void aNationalId_makesItANormalFile() throws Exception {
        long visit = visits.record(doctor.auth(), file, "Head injury");

        add(desk, file, byNationalId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(file))
                .andExpect(jsonPath("$.file_no").value(1))
                .andExpect(jsonPath("$.identifier_type").value("NATIONAL_ID"))
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.phone").value("01001234567"))
                .andExpect(jsonPath("$.birth_date").value("1980-01-15"))
                .andExpect(jsonPath("$.gender").value("M"))
                .andExpect(jsonPath("$.birth_governorate").value("01"))
                .andExpect(jsonPath("$.description").doesNotExist());

        assertThat(waiting()).isEmpty();
        visits.get(doctor.auth(), "/api/v1/patients/" + file + "/visits")
                .andExpect(jsonPath("$[0].id").value(visit));
        send("/api/v1/patients/lookup", desk, Map.of("national_id", nationalId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(file));
        assertThat(jdbc.queryForObject("SELECT a.person_id = p.id FROM access_log a, person p WHERE a.patient_id = ? "
                        + "AND a.action = 'PATIENT_ID_ADDED' AND p.national_id_hash = ?", Boolean.class, file,
                patients.hash(nationalId))).isTrue();
    }

    @Test
    void aPassport_makesItANormalFile_andKeepsTheSexStaffSaw() throws Exception {
        add(nurse, file, PatientFixtures.byPassport("AB1234567", "Mona Ali", "01001234567", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADULT_ATTESTATION_REQUIRED"));

        add(nurse, file, PatientFixtures.byPassport("AB1234567", "Mona Ali", "01001234567", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.identifier_type").value("PASSPORT"))
                .andExpect(jsonPath("$.passport_number").value("AB1234567"))
                .andExpect(jsonPath("$.gender").value("F"))
                .andExpect(jsonPath("$.birth_date").doesNotExist());
        assertThat(waiting()).isEmpty();
    }

    @Test
    void aPersonKnownAtAnotherClinic_isTheSamePerson() throws Exception {
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        long theirs = patients.register(elsewhere.auth(), nationalId, "Mona A. Hassan", "01112223333");

        String answer = add(desk, file, byNationalId()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(person(file)).isEqualTo(person(theirs));
        assertThat(answer).doesNotContain("Hassan", "01112223333");
    }

    /** EMG-5. */
    @Test
    void under21_isRefused_andTheFileStays() throws Exception {
        long visit = visits.record(doctor.auth(), file, "Head injury");
        String young = PatientFixtures.nationalId(LocalDate.now().minusYears(20), "01", true);

        add(desk, file, PatientFixtures.byNationalId(young, "Mona Ali", "01001234567"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MINOR_NOT_SUPPORTED_IN_BETA"));

        assertThat(waiting()).containsExactly(file);
        visits.get(doctor.auth(), "/api/v1/patients/" + file + "/visits")
                .andExpect(jsonPath("$[0].id").value(visit));
    }

    /** EMG-4: the desk learns which file is theirs; a doctor links the two. */
    @Test
    void alreadyAPatientHere_is409_withTheirFile() throws Exception {
        long known = patients.register(desk.auth(), nationalId, "Mona Ali", "01001234567");
        long byPassport = patients.registerByPassport(desk.auth(), "AB1234567", "Omar Said", "01009998888");

        add(desk, file, byNationalId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_EXISTS"))
                .andExpect(jsonPath("$.match.id").value(known));
        add(desk, file, PatientFixtures.byPassport("AB1234567", "Omar Said", "01009998888", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.match.id").value(byPassport));

        assertThat(waiting()).containsExactly(file);
        assertThat(jdbc.queryForObject("SELECT description FROM patient WHERE id = ?", String.class, file))
                .isEqualTo("blue jacket");
        assertThat(jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class,
                known)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
    }

    @Test
    void aSimilarPatient_warnsFirst_neverAboutTheFileItself() throws Exception {
        long named = patients.openWithoutId(nurse.auth(), Map.of("full_name", "Mona Ali", "phone", "01001234567"));
        add(desk, named, byNationalId()).andExpect(status().isOk());

        Map<String, Object> other = PatientFixtures.byNationalId(PatientFixtures.nationalId(1981), "Mona Ali",
                "01001234567");
        add(desk, file, other).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE"))
                .andExpect(jsonPath("$.candidates.length()").value(1))
                .andExpect(jsonPath("$.candidates[0].id").value(named));
        other.put("acknowledge_duplicate_warning", true);
        add(desk, file, other).andExpect(status().isOk());
    }

    @Test
    void refusals() throws Exception {
        long known = patients.register(desk.auth(), PatientFixtures.nationalId(1975), "Omar Said", "01009998888");
        add(desk, known, byNationalId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_HAS_ID"));
        add(desk, file, PatientFixtures.byNationalId("12345678901234", "Mona Ali", "01001234567"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NATIONAL_ID_INVALID"));
        add(desk, file, PatientFixtures.byNationalId(nationalId, null, "01001234567"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field_errors.full_name").exists());
        add(desk, file, PatientFixtures.byNationalId(nationalId, nationalId, "01001234567"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field_errors.full_name").exists());
        add(desk, file, PatientFixtures.byNationalId(nationalId, "Mona Ali", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field_errors.phone").exists());

        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        add(elsewhere, file, byNationalId()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        add(staff.active(clinic, StaffType.ADMIN), file, byNationalId()).andExpect(status().isForbidden());
        assertThat(waiting()).containsExactly(file);
    }

    @Test
    void theNumberIsKeptNowhere() throws Exception {
        long known = patients.register(desk.auth(), nationalId, "Mona Ali", "01001234567");
        List<String> answers = new ArrayList<>();
        answers.add(body(add(desk, file, byNationalId())));
        String fresh = PatientFixtures.nationalId(1981);
        Map<String, Object> request = PatientFixtures.byNationalId(fresh, "Mona Ali", "01001234567");
        answers.add(body(add(desk, file, request)));
        request.put("acknowledge_duplicate_warning", true);
        answers.add(body(add(desk, file, request).andExpect(status().isOk())));

        assertThat(known).isPositive();
        for (String number : List.of(nationalId, fresh)) {
            assertThat(answers).noneMatch(answer -> answer.contains(number));
            for (String table : List.of("patient", "person", "access_log")) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " t WHERE t::text LIKE ?",
                        Integer.class, "%" + number + "%")).as(table).isZero();
            }
        }
    }

    /**
     * Two files, or a file and a registration, for one person at the same moment: one of them gets the
     * person. Only the clinic's lock decides when the person is known already, or comes by passport.
     */
    @Test
    void twoAtOnce_oneWins() throws Exception {
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        for (int round = 0; round < 12; round++) {
            String number = PatientFixtures.nationalId(1982);
            String passport = "RACE" + clinic + "R" + round;
            boolean byPassport = round % 3 == 2;
            if (round % 3 == 1) {
                patients.register(elsewhere.auth(), number, "Round " + round, "01001234567");
            }
            Map<String, Object> request = byPassport
                    ? PatientFixtures.byPassport(passport, "Round " + round, "01001234567", true)
                    : PatientFixtures.byNationalId(number, "Round " + round, "01001234567");
            long first = patients.openWithoutId(nurse.auth(), Map.of());
            long second = patients.openWithoutId(nurse.auth(), Map.of());
            boolean registering = round >= 6;

            List<String> answers = atOnce(
                    () -> outcome(add(desk, first, request)),
                    () -> outcome(registering ? send("/api/v1/patients", nurse, request)
                            : add(nurse, second, request)));

            assertThat(answers).as("round " + round).hasSize(2).contains("PATIENT_EXISTS").contains("done");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ? AND full_name = ?",
                    Integer.class, clinic, "Round " + round)).as("round " + round).isEqualTo(1);
        }
    }

    /** An edit whose page was loaded before the ID was added writes its own field and nothing else. */
    @Test
    void anOlderEdit_keepsTheId() throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        TenantContext.set(clinic);
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                Patient loaded = patientRows.findById(file).orElseThrow();
                try {
                    int added = other.submit(() -> add(desk, file, byNationalId()).andReturn().getResponse()
                            .getStatus()).get(30, TimeUnit.SECONDS);
                    assertThat(added).isEqualTo(200);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                ReflectionTestUtils.setField(loaded, "address", "12 Nile St");
            });
        } finally {
            TenantContext.clear();
            other.shutdownNow();
        }

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM patient WHERE id = ?", file);
        assertThat(row).containsEntry("address", "12 Nile St").containsEntry("identifier_type", "NATIONAL_ID")
                .containsEntry("full_name", "Mona Ali").containsEntry("description", null);
        assertThat(row.get("person_id")).isNotNull();
        assertThat(row.get("birth_date")).hasToString("1980-01-15");
    }

    /**
     * The sex and the description are staff's guesses only while there is no ID: an edit of them that
     * meets the ID being added waits for it, and is then refused like any later one.
     */
    @ParameterizedTest
    @CsvSource({"gender, F", "description, red hat"})
    void anEditOfAGuess_whileTheIdIsAdded_neverReplacesIt(String field, String value) throws Exception {
        jdbc.update("UPDATE patient SET gender = NULL WHERE id = ?", file);
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            TenantContext.set(clinic);
            Future<String> edit = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.queryForList("SELECT 1 FROM patient_file_counter WHERE facility_id = ? FOR UPDATE", clinic);
                jdbc.queryForList("SELECT 1 FROM patient WHERE id = ? FOR UPDATE", file);
                Future<String> waiting = other.submit(() -> outcome(mockMvc.perform(
                        patch("/api/v1/patients/" + file).with(nurse.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(field, value))))));
                try {
                    for (int tries = 0; tries < 400 && jdbc.queryForObject(
                            "SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0; tries++) {
                        Thread.sleep(50);
                    }
                    add(desk, file, byNationalId()).andExpect(status().isOk());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return waiting;
            });

            assertThat(edit.get(30, TimeUnit.SECONDS)).isEqualTo("IMMUTABLE_FIELD");
        } finally {
            TenantContext.clear();
            other.shutdownNow();
        }
        assertThat(jdbc.queryForMap("SELECT gender, description, identifier_type FROM patient WHERE id = ?", file))
                .containsEntry("gender", "M").containsEntry("description", null)
                .containsEntry("identifier_type", "NATIONAL_ID");
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> byNationalId() {
        return PatientFixtures.byNationalId(nationalId, "Mona Ali", "01001234567");
    }

    private ResultActions add(Member who, long patientId, Map<String, Object> body) throws Exception {
        return send("/api/v1/patients/" + patientId + "/identity", who, body);
    }

    private ResultActions send(String path, Member who, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post(path).with(who.auth()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(new HashMap<>(body))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private List<Long> waiting() throws Exception {
        JsonNode page = mapper.readTree(body(mockMvc.perform(get("/api/v1/patients/without-id").with(desk.auth()))));
        List<Long> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }

    private Long person(long patientId) {
        return jdbc.queryForObject("SELECT person_id FROM patient WHERE id = ?", Long.class, patientId);
    }

    /** The refusal's code, or "done". */
    private String outcome(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getStatus() < 300 ? "done"
                : mapper.readTree(body(result)).path("code").asText();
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
