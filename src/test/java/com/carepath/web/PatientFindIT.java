package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.carepath.cache.PatientLookupCache;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
class PatientFindIT extends IntegrationTest {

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
    StringRedisTemplate redis;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private long clinic;
    private Member desk;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        clinic = staff.verifiedClinic();
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
    }

    // ------------------------------------------------------------------ lookup by national ID

    @Test
    void lookup_findsThePatient_andWritesARow() throws Exception {
        String id = PatientFixtures.nationalId(1980);
        long patient = patients.register(desk.auth(), id, "Mona Ali", "01001234567");

        lookup(desk.auth(), id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(patient))
                .andExpect(jsonPath("$.full_name").value("Mona Ali"))
                .andExpect(jsonPath("$.phone_last4").value("4567"))
                .andExpect(jsonPath("$.phone").doesNotExist());

        assertThat(actions(patient)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN");
    }

    @Test
    void lookup_acceptsArabicDigitsAndSpaces() throws Exception {
        String id = PatientFixtures.nationalId(1981);
        long patient = patients.register(desk.auth(), id, "Mona Ali", "01001234567");

        lookup(desk.auth(), PatientFixtures.toArabicDigits(id.substring(0, 5)) + " " + id.substring(5))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(patient));
    }

    @Test
    void lookup_patientOfAnotherClinic_isTheSame404() throws Exception {
        long otherClinic = staff.verifiedClinic();
        Member otherDesk = staff.active(otherClinic, StaffType.RECEPTIONIST);
        String elsewhere = PatientFixtures.nationalId(1975);
        patients.register(otherDesk.auth(), elsewhere, "Hidden Patient", "01001234567");

        JsonNode unknown = body(lookup(desk.auth(), PatientFixtures.nationalId(1976)).andExpect(status().isNotFound()));
        JsonNode otherClinics = body(lookup(desk.auth(), elsewhere).andExpect(status().isNotFound()));

        assertThat(unknown.path("code").asText()).isEqualTo("PATIENT_NOT_FOUND");
        ((ObjectNode) unknown).remove("timestamp");
        ((ObjectNode) otherClinics).remove("timestamp");
        assertThat(otherClinics).isEqualTo(unknown);
    }

    @Test
    void lookup_cacheHit_isStillAuditedAndCurrent() throws Exception {
        String id = PatientFixtures.nationalId(1982);
        long patient = patients.register(desk.auth(), id, "Cached Once", "01001234567");

        lookup(desk.auth(), id).andExpect(status().isOk());
        assertThat(redis.hasKey(PatientLookupCache.key(clinic, hasher.hash(id)))).isTrue();
        jdbc.update("UPDATE patient SET full_name = 'Renamed Since' WHERE id = ?", patient);

        lookup(desk.auth(), id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Renamed Since"));
        assertThat(actions(patient)).containsExactly("REGISTER_PATIENT", "SEARCH_RESULT_SHOWN", "SEARCH_RESULT_SHOWN");
    }

    @Test
    void lookup_cachedIdOfAnotherClinic_fallsThrough() throws Exception {
        long otherClinic = staff.verifiedClinic();
        Member otherDesk = staff.active(otherClinic, StaffType.RECEPTIONIST);
        long hidden = patients.register(otherDesk.auth(), PatientFixtures.nationalId(1970), "Hidden", "01001234567");
        String id = PatientFixtures.nationalId(1971);
        redis.opsForValue().set(PatientLookupCache.key(clinic, hasher.hash(id)), Long.toString(hidden));

        lookup(desk.auth(), id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        assertThat(actions(hidden)).containsExactly("REGISTER_PATIENT");
    }

    @Test
    void lookup_eleventhInAMinute_is429() throws Exception {
        Member busy = staff.active(clinic, StaffType.NURSE);
        for (int i = 0; i < 10; i++) {
            lookup(busy.auth(), PatientFixtures.nationalId(1960 + i)).andExpect(status().isNotFound());
        }
        lookup(busy.auth(), PatientFixtures.nationalId(1990))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PATIENT_LOOKUP_RATE_LIMITED"));
        // Another staff member's allowance is their own.
        lookup(desk.auth(), PatientFixtures.nationalId(1991)).andExpect(status().isNotFound());
    }

    @Test
    void lookup_invalidNumber_is400() throws Exception {
        lookup(desk.auth(), "123").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NATIONAL_ID_INVALID"));
    }

    @Test
    void lookup_byAdminOnly_is403() throws Exception {
        Member admin = staff.active(clinic, StaffType.ADMIN);
        lookup(admin.auth(), PatientFixtures.nationalId(1980)).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ search

    /** Review #7 finding B6: a name search with an ID or phone number in it is refused. */
    @Test
    void search_nameHoldingALongNumber_isRefused() throws Exception {
        for (String q : new String[] {"ID 29001011234567", "Mona ٢٩٠٠١٠١١٢٣٤٥٦٧", "2900101/1234567"}) {
            mockMvc.perform(get("/api/v1/patients/search").param("q", q).param("phone", "01001234567").with(desk.auth()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PATIENT_SEARCH"));
        }
        mockMvc.perform(get("/api/v1/patients/search").param("q", "Mona 2").param("phone", "01001234567").with(desk.auth()))
                .andExpect(status().isOk());
    }

    @Test
    void search_nameNeedsASecondDetail() throws Exception {
        mockMvc.perform(get("/api/v1/patients/search").param("q", "Mona").with(desk.auth()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PATIENT_SEARCH"));
        mockMvc.perform(get("/api/v1/patients/search").with(desk.auth()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PATIENT_SEARCH"));
        mockMvc.perform(get("/api/v1/patients/search").param("phone", "01001234567").with(desk.auth()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PATIENT_SEARCH"));
    }

    @Test
    void search_byNameAndPhone_birthDate_orGender() throws Exception {
        long mona = patients.register(desk.auth(), PatientFixtures.nationalId(
                java.time.LocalDate.of(1984, 5, 6), "01", false), "Mona Ali", "01001234567");

        search("q", "mon", "phone", "0100 123 4567").andExpect(jsonPath("$.items[0].id").value(mona));
        search("q", "mon", "birth_date", "1984-05-06").andExpect(jsonPath("$.items[0].id").value(mona));
        search("q", "mon", "gender", "F").andExpect(jsonPath("$.items[0].id").value(mona));
        search("q", "mon", "gender", "M").andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void search_matchesArabicSpellingVariants() throws Exception {
        long fatma = patients.insert(clinic, 1, "فاطمة أحمد", "01001112222", "F");

        search("q", "فاطمه احمد", "gender", "F")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(fatma))
                .andExpect(jsonPath("$.items[0].full_name").value("فاطمة أحمد"));
    }

    @Test
    void search_treatsPercentAndUnderscoreLiterally() throws Exception {
        long plain = patients.insert(clinic, 1, "Ali Hassan", "01001112222", "M");
        long underscored = patients.insert(clinic, 2, "Mo_na Ali", "01001112223", "M");

        search("q", "%", "gender", "M").andExpect(jsonPath("$.items.length()").value(0));
        search("q", "a_i", "gender", "M").andExpect(jsonPath("$.items.length()").value(0));
        search("q", "o_n", "gender", "M")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(underscored));
        search("q", "ali", "gender", "M").andExpect(jsonPath("$.items.length()").value(2));
        assertThat(plain).isPositive();
    }

    @Test
    void search_capsAt50_withTruncated() throws Exception {
        for (int i = 1; i <= 55; i++) {
            patients.insert(clinic, i, "Crowd Member " + i, "01001110000", "F");
        }

        search("q", "crowd", "gender", "F")
                .andExpect(jsonPath("$.items.length()").value(50))
                .andExpect(jsonPath("$.truncated").value(true));
        search("q", "crowd member 1", "gender", "F")
                .andExpect(jsonPath("$.truncated").value(false));
    }

    @Test
    void search_writesOneRowPerResult() throws Exception {
        long one = patients.insert(clinic, 1, "Twin One", "01001110001", "M");
        long two = patients.insert(clinic, 2, "Twin Two", "01001110002", "M");
        long other = patients.insert(clinic, 3, "Someone Else", "01001110003", "M");

        search("q", "twin", "gender", "M").andExpect(jsonPath("$.items.length()").value(2));

        assertThat(actions(one)).containsExactly("SEARCH_RESULT_SHOWN");
        assertThat(actions(two)).containsExactly("SEARCH_RESULT_SHOWN");
        assertThat(actions(other)).isEmpty();
    }

    @Test
    void search_withNoResults_writesNoRow() throws Exception {
        search("q", "nobody", "gender", "M").andExpect(jsonPath("$.items.length()").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_log WHERE facility_id = ?", Integer.class, clinic))
                .isZero();
    }

    @Test
    void search_showsOnlyPhoneLast4() throws Exception {
        patients.insert(clinic, 1, "Phone Owner", "01009876543", "M");

        String body = search("q", "phone owner", "gender", "M")
                .andExpect(jsonPath("$.items[0].phone_last4").value("6543"))
                .andExpect(jsonPath("$.items[0].phone").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("01009876543");
    }

    @Test
    void search_byFileNumber_neverReturnsAnotherClinic() throws Exception {
        long otherClinic = staff.verifiedClinic();
        long mine = patients.insert(clinic, 7, "Mine Seven", "01001110007", "M");
        patients.insert(otherClinic, 8, "Theirs Eight", "01001110008", "M");

        search("file_no", "7").andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(mine))
                .andExpect(jsonPath("$.items[0].file_no").value(7));
        search("file_no", "٨").andExpect(jsonPath("$.items.length()").value(0));
        assertThat(actions(mine)).containsExactly("SEARCH_RESULT_SHOWN");
    }

    @Test
    void search_nameOfAnotherClinicsPatient_isNotFound() throws Exception {
        long otherClinic = staff.verifiedClinic();
        patients.insert(otherClinic, 1, "Elsewhere Only", "01001110009", "M");

        search("q", "elsewhere", "gender", "M").andExpect(jsonPath("$.items.length()").value(0));
    }

    // ------------------------------------------------------------------ profile

    @Test
    void profile_writesViewProfile() throws Exception {
        long patient = patients.register(desk.auth(), PatientFixtures.nationalId(1983), "Open Me", "01001234567");
        Member doctor = staff.active(clinic, StaffType.DOCTOR);

        mockMvc.perform(get("/api/v1/patients/{id}", patient).with(doctor.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(patient))
                .andExpect(jsonPath("$.full_name").value("Open Me"))
                .andExpect(jsonPath("$.phone").value("01001234567"));

        assertThat(actions(patient)).containsExactly("REGISTER_PATIENT", "VIEW_PROFILE");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT user_id FROM access_log WHERE patient_id = ? AND action = 'VIEW_PROFILE'", patient);
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(doctor.userId());
    }

    @Test
    void profile_ofAnotherClinicsPatient_is404() throws Exception {
        long otherClinic = staff.verifiedClinic();
        long theirs = patients.insert(otherClinic, 1, "Not Yours", "01001110010", "M");

        JsonNode foreign = body(mockMvc.perform(get("/api/v1/patients/{id}", theirs).with(desk.auth()))
                .andExpect(status().isNotFound()));
        JsonNode missing = body(mockMvc.perform(get("/api/v1/patients/{id}", Long.MAX_VALUE).with(desk.auth()))
                .andExpect(status().isNotFound()));

        assertThat(foreign.path("code").asText()).isEqualTo("PATIENT_NOT_FOUND");
        ((ObjectNode) foreign).remove("timestamp");
        ((ObjectNode) missing).remove("timestamp");
        assertThat(foreign).isEqualTo(missing);
        assertThat(actions(theirs)).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions lookup(RequestPostProcessor auth, String nationalId) throws Exception {
        return mockMvc.perform(post("/api/v1/patients/lookup").with(auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("national_id", nationalId))));
    }

    private ResultActions search(String... params) throws Exception {
        var request = get("/api/v1/patients/search").with(desk.auth());
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request).andExpect(status().isOk());
    }

    private JsonNode body(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private List<String> actions(long patientId) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class,
                patientId);
    }
}
