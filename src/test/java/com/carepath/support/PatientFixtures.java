package com.carepath.support;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Patients for the find and edit tests: through the API where the path matters, by SQL for bulk. */
public final class PatientFixtures {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final ArabicNameNormalizer names;
    private final NationalIdHasher hasher;

    public PatientFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc, ArabicNameNormalizer names,
                    NationalIdHasher hasher) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.names = names;
        this.hasher = hasher;
    }

    /** Registers through the API (acknowledging any soft duplicate) and returns the patient id. */
    public long register(RequestPostProcessor auth, String nationalId, String name, String phone) throws Exception {
        return register(auth, byNationalId(nationalId, name, phone));
    }

    /** Registers an adult by passport, as {@link #register(RequestPostProcessor, String, String, String)}. */
    public long registerByPassport(RequestPostProcessor auth, String passport, String name, String phone) throws Exception {
        return register(auth, byPassport(passport, name, phone, true));
    }

    private long register(RequestPostProcessor auth, Map<String, Object> body) throws Exception {
        body.put("acknowledge_duplicate_warning", true);
        String json = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients").with(auth)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(json).path("id").asLong();
    }

    /** Opens a file without an ID through the API and returns the patient id. */
    public long openWithoutId(RequestPostProcessor auth, Map<String, Object> known) throws Exception {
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
    public long insert(long facilityId, long fileNo, String name, String phone, String gender) {
        long person = jdbc.queryForObject("INSERT INTO person (full_name) VALUES (?) RETURNING id", Long.class, name);
        return jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name,
                                     normalized_full_name, phone, gender)
                VALUES (?, ?, ?, 'PASSPORT', ?, ?, ?, ?, ?) RETURNING id""", Long.class,
                facilityId, person, fileNo, "P" + facilityId + "X" + fileNo, name, names.normalize(name), phone, gender);
    }

    public String hash(String nationalId) {
        return hasher.hash(nationalId);
    }

    public static String nationalId(int year) {
        return nationalId(LocalDate.of(year, 1, 15), "01", true);
    }

    public static Map<String, Object> byNationalId(String nationalId, String name, String phone) {
        Map<String, Object> body = new HashMap<>();
        body.put("identifier_type", "NATIONAL_ID");
        body.put("national_id", nationalId);
        body.put("full_name", name);
        body.put("phone", phone);
        return body;
    }

    public static Map<String, Object> byPassport(String passport, String name, String phone, Boolean adult) {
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
