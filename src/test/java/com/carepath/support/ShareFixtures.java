package com.carepath.support;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.security.JwtService;
import com.carepath.support.StaffFixtures.Member;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Sharing a record through the API, both sides of it. */
public final class ShareFixtures {

    private static final String DOCTOR = "/api/v1/patients/{id}/record-share";
    private static final String PATIENT = "/api/v1/portal/record-shares";

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final JwtService jwt;

    public ShareFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc, JwtService jwt) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.jwt = jwt;
    }

    // --- the doctor ---------------------------------------------------------------------------

    public ResultActions ask(Member by, long file) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(DOCTOR + "/requests", file).with(by.auth()));
    }

    /** Asks, and returns the token in the QR. */
    public String code(Member by, long file) throws Exception {
        String link = json(ask(by, file), 201).path("share_link").asString();
        return link.substring(link.indexOf("#token=") + "#token=".length());
    }

    public ResultActions state(Member by, long file) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(DOCTOR, file).with(by.auth()));
    }

    public ResultActions read(Member by, long file) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(DOCTOR + "/record", file).with(by.auth()));
    }

    // --- the patient --------------------------------------------------------------------------

    public ResultActions open(long account, String token) throws Exception {
        return post(account, "/open", Map.of("token", token, "language", "AR"));
    }

    public ResultActions agree(long account, String token, List<Long> clinics) throws Exception {
        return post(account, "/agree", Map.of("token", token, "clinic_ids", clinics, "consent_version", "draft-1",
                "language", "AR"));
    }

    public ResultActions refuse(long account, String token) throws Exception {
        return post(account, "/refuse", Map.of("token", token));
    }

    public ResultActions list(long account) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(PATIENT).header("Authorization", bearer(account)));
    }

    public ResultActions stop(long account, long share) throws Exception {
        return post(account, "/" + share + "/stop", Map.of());
    }

    /** The doctor asks and the patient agrees to these clinics. Returns the share's id. */
    public long shared(Member by, long file, long account, List<Long> clinics) throws Exception {
        return json(agree(account, code(by, file), clinics), 201).path("id").asLong();
    }

    public ResultActions post(long account, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(PATIENT + path).header("Authorization", bearer(account))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new HashMap<>(body))));
    }

    /** A session of the account as it is now. */
    public String bearer(long account) {
        return "Bearer " + jwt.issuePatient(account, jdbc.queryForObject(
                "SELECT credential_version FROM patient_account WHERE id = ?", Integer.class, account));
    }

    // --- both ---------------------------------------------------------------------------------

    public JsonNode json(ResultActions answer, int status) throws Exception {
        var response = answer.andReturn().getResponse();
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        if (response.getStatus() != status) {
            throw new AssertionError("Expected " + status + ", got " + response.getStatus() + ": " + text);
        }
        return mapper.readTree(text);
    }

    /** The refusal's code. */
    public String refused(ResultActions answer, int status) throws Exception {
        return json(answer, status).path("code").asString();
    }

    public int shares(long file) {
        return jdbc.queryForObject("SELECT count(*) FROM record_share WHERE patient_id = ?", Integer.class, file);
    }

    /** How often this file's log says that the shared record was opened. */
    public int openings(long file) {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ? "
                + "AND action = 'VIEW_SHARED_RECORD'", Integer.class, file);
    }

    /** Moves the end of a share, which nothing in the app can. */
    public void endsAt(long share, String when) {
        jdbc.execute((java.sql.Connection connection) -> {
            try (var sql = connection.createStatement()) {
                sql.execute("SET session_replication_role = replica");
                sql.execute("UPDATE record_share SET expires_at = " + when + " WHERE id = " + share);
                sql.execute("SET session_replication_role = DEFAULT");
            }
            return null;
        });
    }
}
