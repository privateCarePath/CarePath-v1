package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** What a request body may hold before anything reads its values (REL-2). */
@AutoConfigureMockMvc
class JsonLimitsIT extends IntegrationTest {

    private static final String SEARCH = "/api/v1/facilities/search";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ArabicNameNormalizer names;
    @Autowired
    private NationalIdHasher hasher;

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"lat\":\"30.1\",\"lng\":31.2,\"radius_km\":5}",
            "{\"lat\":30.1,\"lng\":\"31.2\",\"radius_km\":5}",
            "{\"lat\":30.1,\"lng\":31.2,\"radius_km\":\"5\"}",
            "{\"lat\":\"\",\"lng\":31.2,\"radius_km\":5}"})
    void textForADecimal_is400(String body) throws Exception {
        send(SEARCH, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void realNumbers_areRead() throws Exception {
        send(SEARCH, "{\"lat\":30,\"lng\":31.2,\"radius_km\":5}").andExpect(status().isOk());
    }

    @Test
    void textOver20000Characters_is400Malformed() throws Exception {
        send(SEARCH, mapper.writeValueAsString(Map.of("name", "x".repeat(20_000))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        send(SEARCH, mapper.writeValueAsString(Map.of("name", "x".repeat(20_001))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void textAfterTheJson_is400Malformed() throws Exception {
        String search = "{\"lat\":30,\"lng\":31.2,\"radius_km\":5}";
        send(SEARCH, search + " \n").andExpect(status().isOk());
        for (String extra : new String[] {" {}", "x", "]"}) {
            send(SEARCH, search + extra)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
    }

    /** The longest note the product allows, in the script it is written in, is far from the limit. */
    @Test
    void theLongestArabicNote_isSaved() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        long patient = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                .register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        String diagnosis = "ضغط".repeat(500);
        String notes = "راحة ".repeat(1_999) + "تامة.";

        String answer = mockMvc.perform(post("/api/v1/patients/{id}/visits", patient).with(doctor.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("diagnosis", diagnosis, "notes", notes))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        JsonNode visit = mapper.readTree(answer);
        assertThat(notes).hasSize(10_000);
        assertThat(visit.path("diagnosis").asString()).isEqualTo(diagnosis);
        assertThat(visit.path("notes").asString()).isEqualTo(notes);
    }

    /** Only decimals are strict: an id a client sends as text is still read. */
    @Test
    void anIdSentAsText_stillWorks() throws Exception {
        long clinic = new StaffFixtures(jdbc).verifiedClinic();
        send("/api/v1/auth/login", "{\"email\":\"nobody@example.test\",\"password\":\"wrong-password\","
                + "\"facility_id\":\"" + clinic + "\"}").andExpect(status().isUnauthorized());
    }

    private ResultActions send(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
