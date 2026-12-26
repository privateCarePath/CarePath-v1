package com.carepath.support;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.carepath.domain.StaffType;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Portal access through the API, for the portal tests. */
public final class PortalFixtures {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;

    public PortalFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    public ResultActions status(Member caller, long patientId) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/patients/{id}/portal-access", patientId)
                .with(caller.auth()));
    }

    /** The desk's step: checks the card. The answer never holds a link. */
    public ResultActions checkCard(Member caller, long patientId, String nationalId) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("national_id", nationalId);
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access/card-check", patientId)
                .with(caller.auth()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    /** The doctor's step: a one-time link, while the desk's check is good. */
    public ResultActions giveLink(Member caller, long patientId) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access/setup-link", patientId)
                .with(caller.auth()));
    }

    public ResultActions remove(Member caller, long patientId, String reason) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("reason", reason);
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access/unlink", patientId)
                .with(caller.auth()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    /** Both steps, with a new doctor of the desk's clinic. Returns the raw token from the one-time link. */
    public String setupToken(Member desk, long patientId, String nationalId) throws Exception {
        JsonNode check = json(checkCard(desk, patientId, nationalId));
        if (!check.path("identity_verified").asBoolean()) {
            throw new IllegalStateException("The card check was refused: " + check.path("code"));
        }
        JsonNode json = json(giveLink(new StaffFixtures(jdbc).active(desk.facilityId(), StaffType.DOCTOR), patientId));
        String link = json.path("setup_link").asText("");
        if (!link.contains("#token=")) {
            throw new IllegalStateException("No setup link was given: " + json.path("code"));
        }
        return link.substring(link.indexOf("#token=") + "#token=".length());
    }

    public JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    public long personOf(long patientId) {
        return jdbc.queryForObject("SELECT person_id FROM patient WHERE id = ?", Long.class, patientId);
    }

    /** An ACTIVE account for the patient's person, linked to that patient's clinic, by SQL. */
    public long activeAccount(Member linkedBy, long patientId, String email, String passwordHash) {
        long account = jdbc.queryForObject("INSERT INTO patient_account (person_id, status, email, password_hash, "
                + "activated_at) VALUES (?, 'ACTIVE', ?, ?, now()) RETURNING id", Long.class,
                personOf(patientId), email, passwordHash);
        link(account, patientId, linkedBy);
        return account;
    }

    public void link(long account, long patientId, Member by) {
        jdbc.update("INSERT INTO patient_account_link (patient_account_id, patient_id, facility_id, "
                + "linked_by_staff_role_id) VALUES (?, ?, ?, ?)", account, patientId, by.facilityId(), by.grantId());
    }

    public int activeLinks(long patientId) {
        return jdbc.queryForObject("SELECT count(*) FROM patient_account_link WHERE patient_id = ? "
                + "AND unlinked_at IS NULL", Integer.class, patientId);
    }

    public int accounts(long personId) {
        return jdbc.queryForObject("SELECT count(*) FROM patient_account WHERE person_id = ?", Integer.class, personId);
    }

    public int openTokens(long personId) {
        return jdbc.queryForObject("SELECT count(*) FROM patient_setup_token t JOIN patient_account a "
                + "ON a.id = t.patient_account_id WHERE a.person_id = ? AND t.used_at IS NULL "
                + "AND t.superseded_at IS NULL", Integer.class, personId);
    }

    public int auditRows(long patientId, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ? AND action = ?",
                Integer.class, patientId, action);
    }

    public static String email() {
        return "mona-" + UUID.randomUUID() + "@example.test";
    }
}
