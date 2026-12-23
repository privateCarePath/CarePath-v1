package com.carepath.web;

import java.time.LocalDate;
import java.util.Map;

import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Patients for the find and edit tests: through the API where the path matters, by SQL for bulk. */
final class PatientFixtures {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final ArabicNameNormalizer names;
    private final NationalIdHasher hasher;

    PatientFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc, ArabicNameNormalizer names,
                    NationalIdHasher hasher) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.names = names;
        this.hasher = hasher;
    }

    /** Registers through the API (acknowledging any soft duplicate) and returns the patient id. */
    long register(RequestPostProcessor auth, String nationalId, String name, String phone) throws Exception {
        return register(auth, PatientRegisterIT.byNationalId(nationalId, name, phone));
    }

    /** Registers an adult by passport, as {@link #register(RequestPostProcessor, String, String, String)}. */
    long registerByPassport(RequestPostProcessor auth, String passport, String name, String phone) throws Exception {
        return register(auth, PatientRegisterIT.byPassport(passport, name, phone, true));
    }

    private long register(RequestPostProcessor auth, Map<String, Object> body) throws Exception {
        body.put("acknowledge_duplicate_warning", true);
        String json = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients").with(auth)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(json).path("id").asLong();
    }

    /** Opens a file without an ID through the API and returns the patient id. */
    long openWithoutId(RequestPostProcessor auth, Map<String, Object> known) throws Exception {
        String json = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/without-id").with(auth)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(known)))
                .andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(json).path("id").asLong();
        if (id == 0) {
            throw new IllegalStateException("Opening a file failed: " + json);
        }
        return id;
    }

    /** Inserts a passport patient directly; for bulk rows the search cap needs. */
    long insert(long facilityId, long fileNo, String name, String phone, String gender) {
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES (?) RETURNING id", Long.class, name);
        return jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name,
                                     normalized_full_name, phone, gender)
                VALUES (?, ?, ?, 'PASSPORT', ?, ?, ?, ?, ?) RETURNING id""", Long.class,
                facilityId, person, fileNo, "P" + facilityId + "X" + fileNo, name, names.normalize(name), phone, gender);
    }

    String hash(String nationalId) {
        return hasher.hash(nationalId);
    }

    static String nationalId(int year) {
        return PatientRegisterIT.nationalId(LocalDate.of(year, 1, 15), "01", true);
    }
}
