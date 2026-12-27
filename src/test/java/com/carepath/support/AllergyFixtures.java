package com.carepath.support;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Allergies through the API, for the allergy tests. */
public final class AllergyFixtures {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;

    public AllergyFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    public ResultActions add(RequestPostProcessor by, long patient, String substance, String reaction) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("substance", substance);
        body.put("reaction", reaction);
        return post(by, "/api/v1/patients/" + patient + "/allergies", body);
    }

    public ResultActions noneKnown(RequestPostProcessor by, long patient) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/allergies/none-known", patient).with(by));
    }

    public ResultActions list(RequestPostProcessor by, long patient) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/patients/{id}/allergies", patient).with(by));
    }

    public ResultActions post(RequestPostProcessor by, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(path).with(by)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    /** Adds one and returns its id. */
    public long added(RequestPostProcessor by, long patient, String substance) throws Exception {
        JsonNode list = read(add(by, patient, substance, null), 201);
        return list.path("allergies").get(list.path("allergies").size() - 1).path("id").asLong();
    }

    /** What the file says to this reader. */
    public JsonNode listed(RequestPostProcessor by, long patient) throws Exception {
        return read(list(by, patient), 200);
    }

    public JsonNode read(ResultActions answer, int status) throws Exception {
        var response = answer.andReturn().getResponse();
        String text = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        if (response.getStatus() != status) {
            throw new AssertionError("Expected " + status + ", got " + response.getStatus() + ": " + text);
        }
        return mapper.readTree(text);
    }

    public static List<String> substances(JsonNode list) {
        return list.path("allergies").valueStream().map(a -> a.path("substance").asString()).toList();
    }

    /** A file at the member's clinic in which they are the patient. */
    public long ownFile(Member member) {
        return jdbc.queryForObject("""
                INSERT INTO patient (facility_id, person_id, file_no, identifier_type, passport_number, full_name,
                                     normalized_full_name, phone)
                VALUES (?, ?, 900000 + ?, 'PASSPORT', 'P' || ?, 'Staff Person', 'staff person', '01001234567')
                RETURNING id""", Long.class, member.facilityId(), member.personId(), member.personId(),
                7_000_000 + member.personId());
    }

    /** What the access log holds of this file about allergies, oldest first. */
    public List<String> logged(long patient) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? AND action LIKE '%ALLERG%' "
                + "ORDER BY id", String.class, patient);
    }

    public int rows(long patient) {
        return jdbc.queryForObject("SELECT count(*) FROM allergy_entry WHERE patient_id = ?", Integer.class, patient);
    }

    /** Both at the same moment; their statuses, in this order. */
    public static List<Integer> atOnce(Callable<ResultActions> one, Callable<ResultActions> two) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> answers = List.of(one, two).stream().map(call -> pool.submit(() -> {
                start.await();
                return call.call().andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            return List.of(answers.get(0).get(), answers.get(1).get());
        } finally {
            pool.shutdownNow();
        }
    }
}
