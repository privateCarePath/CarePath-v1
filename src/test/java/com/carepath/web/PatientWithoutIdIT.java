package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Files opened without an ID, and the list of those that wait for one (EMG-1, 2, 6, 7, 9). */
@AutoConfigureMockMvc
class PatientWithoutIdIT extends IntegrationTest {

    private static final String WITHOUT_ID = "/api/v1/patients/without-id";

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
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member nurse;
    private Member desk;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
    }

    @Test
    void aNurseOpensAFile_withNothingKnown() throws Exception {
        patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Omar Said", "01009998888");
        int persons = count("person");

        ResultActions answer = open(nurse, Map.of()).andExpect(status().isCreated());

        JsonNode file = json(answer);
        assertThat(file.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "file_no", "identifier_type", "created_at");
        assertThat(file.path("identifier_type").asText()).isEqualTo("NONE");
        assertThat(file.path("file_no").asLong()).isEqualTo(2);
        long id = file.path("id").asLong();
        answer.andExpect(header().string("Location", "/api/v1/patients/" + id));
        assertThat(count("person")).isEqualTo(persons);
        assertThat(jdbc.queryForList("SELECT action, person_id FROM access_log WHERE patient_id = ?", id))
                .singleElement().satisfies(row -> {
                    assertThat(row.get("action")).isEqualTo("REGISTER_PATIENT");
                    assertThat(row.get("person_id")).isNull();
                });
        mockMvc.perform(get("/api/v1/patients/" + id).with(desk.auth())).andExpect(status().isOk())
                .andExpect(jsonPath("$.identifier_type").value("NONE"));
    }

    @Test
    void everythingTyped_isKept() throws Exception {
        open(doctor, Map.of("full_name", " Mona   Ali ", "phone", "٠١٠٠ ١٢٣ ٤٥٦٧", "gender", "F",
                "description", "about 40,  blue jacket ")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.phone").value("01001234567"))
                .andExpect(jsonPath("$.gender").value("F"))
                .andExpect(jsonPath("$.description").value("about 40, blue jacket"));
    }

    @Test
    void aDoctorRecordsAVisit_straightAway() throws Exception {
        long id = opened(Map.of());

        long visit = visits.record(doctor.auth(), id, "Head injury");

        visits.get(doctor.auth(), "/api/v1/patients/" + id + "/visits").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(visit))
                .andExpect(jsonPath("$[0].diagnosis").value("Head injury"));
    }

    @Test
    void onlyDoctorsAndNursesOpen_andTheDeskReadsTheList() throws Exception {
        Member admin = staff.active(clinic, StaffType.ADMIN);
        open(desk, Map.of()).andExpect(status().isForbidden());
        open(admin, Map.of()).andExpect(status().isForbidden());
        for (Member reader : List.of(doctor, nurse, desk)) {
            list(reader, "").andExpect(status().isOk());
        }
        list(admin, "").andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ?", Integer.class, clinic))
                .isZero();
    }

    /** EMG-9: an ID or a mobile typed as free text would be kept in plain sight. */
    @ParameterizedTest
    @ValueSource(strings = {"29001011234567", "٠١٠٠١٢٣٤٥٦٧", "id 2900-1011-234567"})
    void aLongNumberInFreeText_isRefused(String typed) throws Exception {
        open(nurse, Map.of("description", typed)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.field_errors.description").exists());
        open(nurse, Map.of("full_name", typed)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.full_name").exists());
        send(post("/api/v1/patients").with(desk.auth()),
                PatientFixtures.byNationalId(PatientFixtures.nationalId(1980), typed, "01001234567"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.full_name").exists());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient WHERE facility_id = ?", Integer.class, clinic))
                .isZero();

        long id = opened(Map.of("description", "about 40, room 12"));
        edit(id, Map.of("description", typed)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.description").exists());
        edit(id, Map.of("full_name", typed)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field_errors.full_name").exists());
        assertThat(jdbc.queryForObject("SELECT description FROM patient WHERE id = ?", String.class, id))
                .isEqualTo("about 40, room 12");
    }

    @Test
    void aBadField_is400() throws Exception {
        open(nurse, Map.of("full_name", "A")).andExpect(jsonPath("$.field_errors.full_name").exists());
        open(nurse, Map.of("phone", "0123")).andExpect(jsonPath("$.field_errors.phone").exists());
        open(nurse, Map.of("gender", "X")).andExpect(jsonPath("$.field_errors.gender").exists());
        open(nurse, Map.of("description", "x".repeat(201))).andExpect(jsonPath("$.field_errors.description").exists());
        open(nurse, Map.of("description", "x".repeat(200))).andExpect(status().isCreated());
    }

    /** EMG-7: only a name with a mobile can point at an existing file. */
    @Test
    void aNameAndMobileThatMatch_warnFirst() throws Exception {
        long known = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        Map<String, Object> same = Map.of("full_name", "Mona Ali", "phone", "01001234567");

        open(nurse, same).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POSSIBLE_DUPLICATE"))
                .andExpect(jsonPath("$.candidates[0].id").value(known))
                .andExpect(jsonPath("$.candidates[0].identifier_type").value("NATIONAL_ID"));
        assertThat(actions(known)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");

        open(nurse, Map.of("full_name", "Mona Ali", "phone", "01001234567", "acknowledge_duplicate_warning", true))
                .andExpect(status().isCreated());
        open(nurse, Map.of("full_name", "Mona Ali")).andExpect(status().isCreated());
        open(nurse, Map.of("phone", "01001234567")).andExpect(status().isCreated());
        open(nurse, Map.of()).andExpect(status().isCreated());
        open(nurse, Map.of()).andExpect(status().isCreated());
    }

    @Test
    void theList_showsOnlyFilesWithoutAnId_newestFirst() throws Exception {
        patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Omar Said", "01009998888");
        long first = opened(Map.of("description", "blue jacket", "gender", "M"));
        long second = opened(Map.of("full_name", "Mona Ali"));
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        open(elsewhere, Map.of("description", "someone else's")).andExpect(status().isCreated());

        JsonNode page = json(list(desk, "").andExpect(status().isOk()));

        assertThat(ids(page)).containsExactly(second, first);
        assertThat(page.path("total").asLong()).isEqualTo(2);
        assertThat(page.has("next_cursor")).isFalse();
        JsonNode unknown = page.path("items").get(1);
        assertThat(unknown.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "file_no", "gender", "description", "created_at");
        assertThat(unknown.path("description").asText()).isEqualTo("blue jacket");
        assertThat(actions(first)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
        assertThat(actions(second)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
    }

    @Test
    void pages_neitherRepeatNorSkip_whenAFileArrivesBetween() throws Exception {
        long oldest = opened(Map.of());
        long middle = opened(Map.of());
        long newest = opened(Map.of());

        JsonNode one = json(list(desk, "?size=2"));
        opened(Map.of());
        JsonNode two = json(list(desk, "?size=2&cursor=" + one.path("next_cursor").asText()));

        assertThat(ids(one)).containsExactly(newest, middle);
        assertThat(one.path("total").asLong()).isEqualTo(3);
        assertThat(ids(two)).containsExactly(oldest);
        assertThat(two.path("total").asLong()).isEqualTo(4);
        assertThat(two.has("next_cursor")).isFalse();
    }

    @Test
    void aBadCursorOrSize_is400() throws Exception {
        for (String query : List.of("?cursor=zzz", "?size=0", "?size=101")) {
            list(desk, query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
    }

    @Test
    void searchFindsIt() throws Exception {
        long unknown = opened(Map.of());
        long named = opened(Map.of("full_name", "Mona Ali", "phone", "01001234567"));
        long fileNo = jdbc.queryForObject("SELECT file_no FROM patient WHERE id = ?", Long.class, unknown);

        mockMvc.perform(get("/api/v1/patients/search").param("file_no", "" + fileNo).with(desk.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(unknown))
                .andExpect(jsonPath("$.items[0].identifier_type").value("NONE"))
                .andExpect(jsonPath("$.items[0].full_name").doesNotExist());
        mockMvc.perform(get("/api/v1/patients/search").param("q", "mona").param("phone", "01001234567")
                        .with(desk.auth())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(named));
    }

    @Test
    void theDetails_canBeFilledIn() throws Exception {
        long id = opened(Map.of("description", "blue jacket", "gender", "M"));

        edit(id, Map.of("full_name", "Mona Ali", "phone", "01001234567", "gender", "F", "description", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.phone").value("01001234567"))
                .andExpect(jsonPath("$.gender").value("F"))
                .andExpect(jsonPath("$.description").doesNotExist());
        edit(id, Map.of("gender", "")).andExpect(status().isOk()).andExpect(jsonPath("$.gender").doesNotExist());
    }

    @Test
    void aFileWithAnId_takesNeitherSexNorDescription() throws Exception {
        long known = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        for (Map<String, Object> body : List.<Map<String, Object>>of(Map.of("gender", "F"),
                Map.of("description", "blue jacket"))) {
            edit(known, body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("IMMUTABLE_FIELD"));
        }
    }

    /** EMG-6. */
    @Test
    void thePortalStaysClosed() throws Exception {
        long id = opened(Map.of("full_name", "Mona Ali"));
        String portal = "/api/v1/patients/" + id + "/portal-access";

        visits.get(doctor.auth(), portal).andExpect(status().isOk())
                .andExpect(jsonPath("$.identity_verified").value(false))
                .andExpect(jsonPath("$.access").value("NONE"));
        visits.post(desk.auth(), portal + "/card-check", Map.of("national_id", PatientFixtures.nationalId(1980)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_NEEDS_NATIONAL_ID"));
        visits.post(doctor.auth(), portal + "/setup-link", Map.of()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_NEEDS_NATIONAL_ID"));
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions open(Member who, Map<String, Object> body) throws Exception {
        return send(post(WITHOUT_ID).with(who.auth()), body);
    }

    private long opened(Map<String, Object> body) throws Exception {
        return json(open(nurse, body).andExpect(status().isCreated())).path("id").asLong();
    }

    private ResultActions edit(long id, Map<String, Object> body) throws Exception {
        return send(patch("/api/v1/patients/" + id).with(nurse.auth()), body);
    }

    private ResultActions send(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            Map<String, Object> body) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private ResultActions list(Member who, String query) throws Exception {
        return mockMvc.perform(get(WITHOUT_ID + query).with(who.auth()));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private List<String> actions(long patientId) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class,
                patientId);
    }
}
