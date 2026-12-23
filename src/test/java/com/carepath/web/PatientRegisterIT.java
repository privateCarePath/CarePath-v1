package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
public class PatientRegisterIT extends IntegrationTest {

    private static final Pattern FOURTEEN_DIGITS = Pattern.compile("\\d{14}");
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;

    private StaffFixtures staff;
    private long clinic;
    private Member desk;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
    }

    // ------------------------------------------------------------------ national ID

    @Test
    void register_byNationalId_derivesBirthDateSexAndGovernorate_andNeverReturnsTheNumber() throws Exception {
        String id = nationalId(LocalDate.of(1990, 3, 15), "01", true);

        MockHttpServletResponse response = register(desk.auth(), byNationalId(id, "Mona Ali", "01001234567"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file_no").value(1))
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.identifier_type").value("NATIONAL_ID"))
                .andExpect(jsonPath("$.birth_date").value("1990-03-15"))
                .andExpect(jsonPath("$.gender").value("M"))
                .andExpect(jsonPath("$.birth_governorate").value("01"))
                .andExpect(jsonPath("$.phone").value("01001234567"))
                .andExpect(jsonPath("$.age").isNumber())
                .andExpect(jsonPath("$.passport_number").doesNotExist())
                .andReturn().getResponse();

        String body = response.getContentAsString();
        assertThat(FOURTEEN_DIGITS.matcher(body).find()).as("no 14-digit run in " + body).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ?", Integer.class, clinic))
                .isEqualTo(1);
    }

    @Test
    void register_under21_is422Minor() throws Exception {
        String id = nationalId(LocalDate.now(CAIRO).minusYears(21).plusDays(1), "01", false);

        register(desk.auth(), byNationalId(id, "Young Person", "01001234567"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MINOR_NOT_SUPPORTED_IN_BETA"));
        assertThat(patients()).isZero();
    }

    @Test
    void register_exactly21Today_isAccepted() throws Exception {
        String id = nationalId(LocalDate.now(CAIRO).minusYears(21), "01", false);

        register(desk.auth(), byNationalId(id, "Just Adult", "01001234567"))
                .andExpect(status().isCreated());
    }

    @Test
    void register_invalidNationalId_is400OnNationalId() throws Exception {
        register(desk.auth(), byNationalId("29013450112345", "Bad Date", "01001234567"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NATIONAL_ID_INVALID"));
        register(desk.auth(), byNationalId(null, "No Number", "01001234567"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NATIONAL_ID_INVALID"));
    }

    @Test
    void register_acceptsArabicDigitsAndSpaces() throws Exception {
        String id = nationalId(LocalDate.of(1985, 7, 2), "21", false);
        String arabicId = toArabicDigits(id.substring(0, 7)) + " " + toArabicDigits(id.substring(7));

        register(desk.auth(), byNationalId(arabicId, "Sara Hassan", "٠١٠٠ ١٢٣ ٤٥٦٧"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.phone").value("01001234567"))
                .andExpect(jsonPath("$.birth_date").value("1985-07-02"));

        // The same number typed in Western digits is the same person: an exact duplicate.
        register(desk.auth(), byNationalId(id, "Sara Hassan", "01001234567"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_EXISTS"));
    }

    @Test
    void register_invalidMobile_is400() throws Exception {
        String id = nationalId(LocalDate.of(1980, 1, 1), "01", true);
        register(desk.auth(), byNationalId(id, "Bad Phone", "01301234567"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.phone").exists());
    }

    @Test
    void register_samePersonTwice_is409PatientExists_withMatch() throws Exception {
        String id = nationalId(LocalDate.of(1970, 5, 5), "02", true);
        long first = idOf(register(desk.auth(), byNationalId(id, "Omar Said", "01101234567"))
                .andExpect(status().isCreated()));

        Map<String, Object> again = byNationalId(id, "Omar Saeed", "01201234567");
        again.put("acknowledge_duplicate_warning", true);
        register(desk.auth(), again)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_EXISTS"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.match.id").value(first))
                .andExpect(jsonPath("$.match.file_no").value(1))
                .andExpect(jsonPath("$.match.full_name").value("Omar Said"))
                .andExpect(jsonPath("$.match.phone_last4").value("4567"))
                .andExpect(jsonPath("$.match.phone").doesNotExist())
                .andExpect(jsonPath("$.candidates").doesNotExist());
        assertThat(patients()).isEqualTo(1);
    }

    @Test
    void register_sameNationalIdAtAnotherClinic_reusesThePerson() throws Exception {
        String id = nationalId(LocalDate.of(1966, 9, 9), "12", false);
        long otherClinic = staff.verifiedClinic();
        Member otherDesk = staff.active(otherClinic, StaffType.NURSE);

        long here = idOf(register(desk.auth(), byNationalId(id, "Hoda Kamal", "01501234567"))
                .andExpect(status().isCreated()));
        long there = idOf(register(otherDesk.auth(), byNationalId(id, "Hoda Kamal", "01501234567"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file_no").value(1)));

        assertThat(personOf(here)).isEqualTo(personOf(there));
    }

    // ------------------------------------------------------------------ passport

    @Test
    void register_passport_requiresAdultTick() throws Exception {
        Map<String, Object> body = byPassport("ab1234567", "John Smith", "01001234567", null);
        register(desk.auth(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADULT_ATTESTATION_REQUIRED"));
        body.put("adult_attested", false);
        register(desk.auth(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADULT_ATTESTATION_REQUIRED"));
        assertThat(patients()).isZero();
    }

    @Test
    void register_passport_storesNoBirthDateOrSex() throws Exception {
        long id = idOf(register(desk.auth(), byPassport(" ab1234567 ", "John Smith", "01001234567", true))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.identifier_type").value("PASSPORT"))
                .andExpect(jsonPath("$.passport_number").value("AB1234567"))
                .andExpect(jsonPath("$.birth_date").doesNotExist())
                .andExpect(jsonPath("$.gender").doesNotExist())
                .andExpect(jsonPath("$.age").doesNotExist()));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT birth_date, gender, birth_governorate, passport_number FROM patient WHERE id = ?", id);
        assertThat(row.get("birth_date")).isNull();
        assertThat(row.get("gender")).isNull();
        assertThat(row.get("birth_governorate")).isNull();
        assertThat(row.get("passport_number")).isEqualTo("AB1234567");
    }

    @Test
    void register_badPassportNumber_is400() throws Exception {
        register(desk.auth(), byPassport("AB-12", "John Smith", "01001234567", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.passport_number").exists());
    }

    @Test
    void register_samePassportTwice_is409() throws Exception {
        long first = idOf(register(desk.auth(), byPassport("XY998877", "Anna Berg", "01001234567", true))
                .andExpect(status().isCreated()));
        Map<String, Object> again = byPassport("xy998877", "Ann Berg", "01101234567", true);
        again.put("acknowledge_duplicate_warning", true);
        register(desk.auth(), again)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_EXISTS"))
                .andExpect(jsonPath("$.match.id").value(first));
    }

    // ------------------------------------------------------------------ soft duplicates

    @Test
    void register_sameNameAndPhone_is409PossibleDuplicate_thenAcknowledgeCreates() throws Exception {
        long first = idOf(register(desk.auth(),
                byNationalId(nationalId(LocalDate.of(1975, 2, 2), "01", true), "Karim Adel", "01001110000"))
                .andExpect(status().isCreated()));

        Map<String, Object> second =
                byNationalId(nationalId(LocalDate.of(1978, 8, 8), "01", true), "  karim   ADEL ", "01001110000");
        register(desk.auth(), second)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE"))
                .andExpect(jsonPath("$.candidates.length()").value(1))
                .andExpect(jsonPath("$.candidates[0].id").value(first))
                .andExpect(jsonPath("$.candidates[0].phone_last4").value("0000"))
                .andExpect(jsonPath("$.match").doesNotExist());
        assertThat(patients()).isEqualTo(1);

        second.put("acknowledge_duplicate_warning", true);
        register(desk.auth(), second)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file_no").value(2));
    }

    @Test
    void register_sameNormalisedNameAndBirthDate_is409PossibleDuplicate() throws Exception {
        LocalDate born = LocalDate.of(1988, 4, 20);
        long first = idOf(register(desk.auth(), byNationalId(nationalId(born, "01", true), "أحمد محمود", "01001112222"))
                .andExpect(status().isCreated()));

        register(desk.auth(), byNationalId(nationalId(born, "02", true), "احمد محمود", "01203334444"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE"))
                .andExpect(jsonPath("$.candidates[0].id").value(first));
    }

    @Test
    void register_sameNameDifferentPhoneAndBirthDate_isNotADuplicate() throws Exception {
        register(desk.auth(), byNationalId(nationalId(LocalDate.of(1960, 1, 1), "01", true), "Ali Hassan", "01001112222"))
                .andExpect(status().isCreated());
        register(desk.auth(), byNationalId(nationalId(LocalDate.of(1961, 1, 1), "01", true), "Ali Hassan", "01003334444"))
                .andExpect(status().isCreated());
    }

    // ------------------------------------------------------------------ file numbers

    @Test
    void register_fileNumbersCountPerClinic() throws Exception {
        long clinicB = staff.verifiedClinic();
        Member deskB = staff.active(clinicB, StaffType.DOCTOR);

        register(desk.auth(), byPassport("FILEA0001", "Patient One", "01001230001", true))
                .andExpect(jsonPath("$.file_no").value(1));
        register(desk.auth(), byPassport("FILEA0002", "Patient Two", "01001230002", true))
                .andExpect(jsonPath("$.file_no").value(2));
        register(deskB.auth(), byPassport("FILEB0001", "Patient Three", "01001230003", true))
                .andExpect(jsonPath("$.file_no").value(1));
    }

    @Test
    void concurrentRegistration_ofTheSamePerson_yieldsOneCreatedAndOneExists() throws Exception {
        String id = nationalId(LocalDate.of(1955, 12, 12), "03", false);
        String json = mapper.writeValueAsString(byNationalId(id, "Race Twice", "01001239999"));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return mockMvc.perform(post("/api/v1/patients").with(desk.auth())
                            .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
                }));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<MockHttpServletResponse> call : calls) {
                MockHttpServletResponse response = call.get();
                outcomes.add(response.getStatus() == 201 ? "201"
                        : response.getStatus() + " " + mapper.readTree(response.getContentAsString()).path("code").asText());
            }
            assertThat(outcomes).containsExactlyInAnyOrder("201", "409 PATIENT_EXISTS");
        } finally {
            pool.shutdownNow();
        }
        assertThat(patients()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ audit

    @Test
    void register_writesOneRegisterPatientRow() throws Exception {
        long id = idOf(register(desk.auth(),
                byNationalId(nationalId(LocalDate.of(1992, 6, 6), "01", false), "Audit Me", "01001231111"))
                .andExpect(status().isCreated()));

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM access_log WHERE patient_id = ?", id);
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("action")).isEqualTo("REGISTER_PATIENT");
        assertThat(((Number) row.get("facility_id")).longValue()).isEqualTo(clinic);
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(desk.userId());
        assertThat(((Number) row.get("person_id")).longValue()).isEqualTo(personOf(id));
        assertThat(row.get("actor_staff_types")).isEqualTo("RECEPTIONIST");
        assertThat(row.get("staff_role_id")).isNull();
    }

    @Test
    void refusedRegistration_writesNoRow() throws Exception {
        register(desk.auth(), byPassport("NOROW0001", "No Row", "01001234567", null))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_log WHERE facility_id = ?", Integer.class, clinic))
                .isZero();
    }

    /** The 409 shows the existing patient: that is a read, so it is logged, though the registration is not. */
    @Test
    void refusedAsExisting_logsTheMatchAsShown() throws Exception {
        String id = nationalId(LocalDate.of(1971, 6, 6), "02", true);
        long first = idOf(register(desk.auth(), byNationalId(id, "Shown Match", "01101112233"))
                .andExpect(status().isCreated()));

        register(desk.auth(), byNationalId(id, "Shown Match", "01101112233"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_EXISTS"));

        assertThat(actionsOn(first)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
        assertThat(rowsHere()).isEqualTo(2);
    }

    @Test
    void refusedAsPossibleDuplicate_logsEachCandidateAsShown() throws Exception {
        long first = idOf(register(desk.auth(),
                byNationalId(nationalId(LocalDate.of(1972, 7, 7), "01", true), "Twin Name", "01001119999"))
                .andExpect(status().isCreated()));

        register(desk.auth(),
                byNationalId(nationalId(LocalDate.of(1974, 4, 4), "01", true), "Twin Name", "01001119999"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE"));

        assertThat(actionsOn(first)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
        assertThat(rowsHere()).isEqualTo(2);
    }

    private List<String> actionsOn(long patientId) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class,
                patientId);
    }

    private int rowsHere() {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE facility_id = ?", Integer.class, clinic);
    }

    // ------------------------------------------------------------------ access and shape

    @Test
    void register_byAdminOnly_is403() throws Exception {
        Member admin = staff.active(clinic, StaffType.ADMIN);
        register(admin.auth(), byPassport("ADMIN0001", "Admin Try", "01001234567", true))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(patients()).isZero();
    }

    @Test
    void register_anonymous_is401() throws Exception {
        mockMvc.perform(post("/api/v1/patients").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(byPassport("ANON00001", "Anon", "01001234567", true))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void register_unknownField_is400() throws Exception {
        Map<String, Object> body = byNationalId(nationalId(LocalDate.of(1990, 1, 1), "01", true), "Extra", "01001234567");
        body.put("birth_date", "1990-01-01");
        register(desk.auth(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_FIELD"));
    }

    @Test
    void register_shortName_is400() throws Exception {
        register(desk.auth(), byPassport("SHORT0001", "A", "01001234567", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.full_name").exists());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions register(RequestPostProcessor auth, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/patients").with(auth)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private long idOf(ResultActions result) throws Exception {
        JsonNode body = mapper.readTree(result.andReturn().getResponse().getContentAsString());
        return body.path("id").asLong();
    }

    private int patients() {
        return jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ?", Integer.class, clinic);
    }

    private long personOf(long patientId) {
        return jdbc.queryForObject("SELECT person_id FROM patient WHERE id = ?", Long.class, patientId);
    }

    public static Map<String, Object> byNationalId(String nationalId, String name, String phone) {
        Map<String, Object> body = new HashMap<>();
        body.put("identifier_type", "NATIONAL_ID");
        body.put("national_id", nationalId);
        body.put("full_name", name);
        body.put("phone", phone);
        return body;
    }

    static Map<String, Object> byPassport(String passport, String name, String phone, Boolean adult) {
        Map<String, Object> body = new HashMap<>();
        body.put("identifier_type", "PASSPORT");
        body.put("passport_number", passport);
        body.put("full_name", name);
        body.put("phone", phone);
        if (adult != null) {
            body.put("adult_attested", adult);
        }
        return body;
    }

    /** Counts through the 50,000 numbers one birth date, governorate and sex can have, from a random start. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(ThreadLocalRandom.current().nextInt(50_000));

    /**
     * A valid 14-digit national ID for the given birth date, governorate and sex, new in this run:
     * the tests share one database, where a repeated number is the same person.
     */
    public static String nationalId(LocalDate born, String governorate, boolean male) {
        int century = born.getYear() >= 2000 ? 3 : 2;
        int next = Math.floorMod(NEXT_ID.getAndIncrement(), 50_000);
        int serial = next % 1000;
        int sex = next / 1000 % 5 * 2 + (male ? 1 : 0);
        return String.format("%d%02d%02d%02d%s%03d%d%d", century, born.getYear() % 100, born.getMonthValue(),
                born.getDayOfMonth(), governorate, serial, sex, next / 5000);
    }

    public static String toArabicDigits(String digits) {
        StringBuilder out = new StringBuilder();
        for (char c : digits.toCharArray()) {
            out.append(Character.isDigit(c) ? (char) ('٠' + (c - '0')) : c);
        }
        return out.toString();
    }
}
