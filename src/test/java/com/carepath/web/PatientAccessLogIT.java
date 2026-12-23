package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@AutoConfigureMockMvc
class PatientAccessLogIT extends IntegrationTest {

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
    private long clinic;
    private Member admin;
    private Member doctor;
    private Member nurse;
    private long patient;
    private final Instant base = Instant.parse("2026-11-01T08:00:00.123456Z");

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        jdbc.update("UPDATE app_user SET full_name = 'Dr Hany' WHERE id = ?", doctor.userId());
        jdbc.update("UPDATE app_user SET full_name = 'Nurse Salma' WHERE id = ?", nurse.userId());
        patient = patients.insert(clinic, 1, "Logged Patient", "01001234567", "F");
    }

    @Test
    void accessLog_listsNewestFirst_withActorNames() throws Exception {
        row(doctor, "DOCTOR", "REGISTER_PATIENT", base);
        row(nurse, "NURSE", "VIEW_PROFILE", base.plusSeconds(60));
        row(doctor, "DOCTOR,NURSE", "UPDATE_PATIENT", base.plusSeconds(120));

        JsonNode page = page(null, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString().transform(this::json);

        assertThat(page.path("items")).hasSize(3);
        JsonNode newest = page.path("items").get(0);
        assertThat(newest.path("action").asText()).isEqualTo("UPDATE_PATIENT");
        assertThat(newest.path("actor_name").asText()).isEqualTo("Dr Hany");
        assertThat(newest.path("actor_staff_types").asText()).isEqualTo("DOCTOR,NURSE");
        assertThat(OffsetDateTime.parse(newest.path("at").asText()).toInstant()).isEqualTo(base.plusSeconds(120));
        assertThat(page.path("items").get(1).path("actor_name").asText()).isEqualTo("Nurse Salma");
        assertThat(page.path("items").get(2).path("action").asText()).isEqualTo("REGISTER_PATIENT");
        assertThat(page.path("next_cursor").isMissingNode() || page.path("next_cursor").isNull()).isTrue();
    }

    @Test
    void accessLog_pagesWithACursor_noGapsNoRepeats() throws Exception {
        // 31 rows; three share one instant and straddle the first page boundary (positions 9–11).
        for (int i = 0; i < 31; i++) {
            Instant at = (i >= 19 && i <= 21) ? base.plusSeconds(19) : base.plusSeconds(i);
            row(i % 2 == 0 ? doctor : nurse, "DOCTOR", "VIEW_PROFILE_" + i, at);
        }
        List<String> expected = jdbc.queryForList(
                "SELECT action FROM access_log WHERE patient_id = ? ORDER BY \"timestamp\" DESC, id DESC",
                String.class, patient);

        List<String> seen = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = json(page(cursor, 10).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());
            sizes.add(page.path("items").size());
            page.path("items").forEach(item -> seen.add(item.path("action").asText()));
            JsonNode next = page.path("next_cursor");
            cursor = next.isMissingNode() || next.isNull() ? null : next.asText();
        } while (cursor != null);

        assertThat(sizes).containsExactly(10, 10, 10, 1);
        assertThat(seen).isEqualTo(expected);
    }

    @Test
    void accessLog_exactlyOneFullPage_hasNoNextCursor() throws Exception {
        for (int i = 0; i < 10; i++) {
            row(doctor, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(i));
        }
        page(null, 10).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(10))
                .andExpect(jsonPath("$.next_cursor").doesNotExist());
    }

    @Test
    void accessLog_defaultSizeIs25() throws Exception {
        for (int i = 0; i < 30; i++) {
            row(doctor, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(i));
        }
        page(null, null).andExpect(jsonPath("$.items.length()").value(25))
                .andExpect(jsonPath("$.next_cursor").isString());
    }

    @Test
    void accessLog_tamperedCursor_is400() throws Exception {
        String wrongVersion = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v9:1:2:3".getBytes(StandardCharsets.UTF_8));
        for (String cursor : List.of("not*base64", wrongVersion, "djE6YWJjOmRlZjpnaGk")) {
            page(cursor, 10).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
    }

    @Test
    void accessLog_size0or101_is400() throws Exception {
        page(null, 0).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        page(null, 101).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        page(null, 100).andExpect(status().isOk());
        page(null, 1).andExpect(status().isOk());
    }

    @Test
    void accessLog_ofAnotherClinicsPatient_is404() throws Exception {
        long otherClinic = staff.verifiedClinic();
        long theirs = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                .insert(otherClinic, 1, "Not Yours", "01001110010", "M");
        jdbc.update("INSERT INTO access_log (facility_id, patient_id, action) VALUES (?, ?, 'VIEW_PROFILE')",
                otherClinic, theirs);

        mockMvc.perform(get("/api/v1/patients/{id}/access-log", theirs).with(admin.auth()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
    }

    @Test
    void accessLog_showsOnlyThisClinicsRows() throws Exception {
        long otherClinic = staff.verifiedClinic();
        row(doctor, "DOCTOR", "VIEW_PROFILE", base);
        // A row naming this patient id but written by another clinic is not this clinic's to read.
        jdbc.update("INSERT INTO access_log (facility_id, patient_id, action) VALUES (?, ?, 'FOREIGN')",
                otherClinic, patient);

        page(null, null).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].action").value("VIEW_PROFILE"));
    }

    /** The administrator sees that the patient looked, and nothing about where else they are treated. */
    @Test
    void accessLog_marksThePatientsOwnReads_andShowsOnlyThisClinics() throws Exception {
        row(doctor, "DOCTOR", "VIEW_VISIT_HISTORY", base);
        String own = "INSERT INTO access_log (facility_id, actor_type, patient_account_id, patient_id, person_id, "
                + "action, \"timestamp\") SELECT ?, 'PATIENT', 9, id, person_id, ?, ? FROM patient WHERE id = ?";
        jdbc.update(own, clinic, "PORTAL_VIEW_HISTORY", base.plusSeconds(60).atOffset(ZoneOffset.UTC), patient);
        jdbc.update(own, staff.verifiedClinic(), "PORTAL_VIEW_VISIT", base.plusSeconds(90).atOffset(ZoneOffset.UTC), patient);

        page(null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].action").value("PORTAL_VIEW_HISTORY"))
                .andExpect(jsonPath("$.items[0].actor_type").value("PATIENT"))
                .andExpect(jsonPath("$.items[0].actor_name").doesNotExist())
                .andExpect(jsonPath("$.items[0].actor_staff_types").doesNotExist())
                .andExpect(jsonPath("$.items[1].actor_type").value("STAFF"))
                .andExpect(jsonPath("$.items[1].actor_name").value("Dr Hany"));
    }

    @Test
    void accessLog_byDoctor_is403() throws Exception {
        mockMvc.perform(get("/api/v1/patients/{id}/access-log", patient).with(doctor.auth()))
                .andExpect(status().isForbidden());
    }

    @Test
    void accessLog_readingIsNotLogged() throws Exception {
        row(doctor, "DOCTOR", "VIEW_PROFILE", base);
        int before = jdbc.queryForObject("SELECT count(*) FROM access_log", Integer.class);

        page(null, null).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_log", Integer.class)).isEqualTo(before);
    }

    private void row(Member actor, String staffTypes, String action, Instant at) {
        jdbc.update("""
                INSERT INTO access_log (facility_id, user_id, actor_staff_types, patient_id, action, "timestamp")
                VALUES (?, ?, ?, ?, ?, ?)""", clinic, actor.userId(), staffTypes, patient, action,
                Timestamp.from(at.truncatedTo(ChronoUnit.MICROS)));
    }

    private ResultActions page(String cursor, Integer size) throws Exception {
        var request = get("/api/v1/patients/{id}/access-log", patient).with(admin.auth());
        if (cursor != null) {
            request.param("cursor", cursor);
        }
        if (size != null) {
            request.param("size", size.toString());
        }
        return mockMvc.perform(request);
    }

    private JsonNode json(String body) {
        try {
            return mapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
