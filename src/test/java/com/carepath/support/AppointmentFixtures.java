package com.carepath.support;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Appointments through the API, for the appointment tests. */
public final class AppointmentFixtures {

    public static final String PATH = "/api/v1/appointments";

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;

    public AppointmentFixtures(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    /** A booking for a patient's file. */
    public static Map<String, Object> ofFile(Member doctor, LocalDate day, long patient) {
        Map<String, Object> body = place(doctor, day);
        body.put("patient_id", patient);
        return body;
    }

    /** A booking by phone, for someone without a file. */
    public static Map<String, Object> ofName(Member doctor, LocalDate day, String name, String phone) {
        Map<String, Object> body = place(doctor, day);
        body.put("full_name", name);
        body.put("phone", phone);
        return body;
    }

    private static Map<String, Object> place(Member doctor, LocalDate day) {
        Map<String, Object> body = new HashMap<>();
        body.put("doctor_id", doctor.userId());
        body.put("day", day.toString());
        return body;
    }

    public ResultActions book(RequestPostProcessor by, Map<String, Object> body) throws Exception {
        return post(by, PATH, body);
    }

    /** Books and returns the id. */
    public long booked(RequestPostProcessor by, Map<String, Object> body) throws Exception {
        return read(book(by, body), 201).path("id").asLong();
    }

    /** The next step of an appointment that is in this state now. */
    public ResultActions step(RequestPostProcessor by, long id, String from, String to) throws Exception {
        return stepSeen(by, id, seen(id, from), to);
    }

    /** The step of someone who saw this version, which may be an old one. */
    public ResultActions stepSeen(RequestPostProcessor by, long id, int version, String to) throws Exception {
        return post(by, PATH + "/" + id + "/status", Map.of("version", version, "to", to));
    }

    /** A patient with a file who is here now, booked or not. */
    public ResultActions walkIn(RequestPostProcessor by, Member doctor, long patient) throws Exception {
        return post(by, PATH + "/arrivals", Map.of("doctor_id", doctor.userId(), "patient_id", patient));
    }

    /** The same, and returns the id. */
    public long arrived(RequestPostProcessor by, Member doctor, long patient) throws Exception {
        return read(walkIn(by, doctor, patient), 200).path("id").asLong();
    }

    public ResultActions callNext(RequestPostProcessor by, Member doctor) throws Exception {
        return post(by, PATH + "/call-next", Map.of("doctor_id", doctor.userId()));
    }

    /** What was written of each step, oldest first: "from>to", by whom, with the visit if there is one. */
    public List<Map<String, Object>> events(long id) {
        return jdbc.queryForList("SELECT coalesce(from_status, '') || '>' || to_status AS step, by_user, visit_id, "
                + "doctor_id, number FROM appointment_event WHERE appointment_id = ? ORDER BY id", id);
    }

    public List<String> steps(long id) {
        return events(id).stream().map(event -> (String) event.get("step")).toList();
    }

    /** Marks someone as arrived, with the file that was just found or made for them. */
    public ResultActions arrive(RequestPostProcessor by, long id, long patient) throws Exception {
        return post(by, PATH + "/" + id + "/status", Map.of("version", seen(id, "BOOKED"), "to", "WAITING", "patient_id", patient));
    }

    public ResultActions move(RequestPostProcessor by, long id, String from, Member doctor, LocalDate day, String time)
            throws Exception {
        return moveSeen(by, id, seen(id, from), doctor, day, time);
    }

    public ResultActions moveSeen(RequestPostProcessor by, long id, int version, Member doctor, LocalDate day, String time)
            throws Exception {
        Map<String, Object> body = place(doctor, day);
        body.put("version", version);
        body.put("time", time);
        return post(by, PATH + "/" + id + "/move", body);
    }

    public ResultActions day(RequestPostProcessor by, long doctorId, Object day) throws Exception {
        var request = MockMvcRequestBuilders.get(PATH).with(by).param("doctor_id", String.valueOf(doctorId));
        return mockMvc.perform(day == null ? request : request.param("day", day.toString()));
    }

    public ResultActions doctors(RequestPostProcessor by) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(PATH + "/doctors").with(by));
    }

    /** The rows of a doctor's day, as this reader sees them. */
    public List<JsonNode> list(RequestPostProcessor by, Member doctor, LocalDate day) throws Exception {
        return read(day(by, doctor.userId(), day), 200).path("appointments").valueStream().toList();
    }

    public ResultActions post(RequestPostProcessor by, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(path).with(by)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    public JsonNode read(ResultActions answer, int status) throws Exception {
        var response = answer.andReturn().getResponse();
        String text = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        if (response.getStatus() != status) {
            throw new AssertionError("Expected " + status + ", got " + response.getStatus() + ": " + text);
        }
        return mapper.readTree(text);
    }

    /** Puts it on another day, which the API lets nobody do for the past. */
    public void backdate(long id, LocalDate day) {
        jdbc.update("UPDATE appointment SET day = ? WHERE id = ?", day, id);
    }

    public int version(long id) {
        return jdbc.queryForObject("SELECT version FROM appointment WHERE id = ?", Integer.class, id);
    }

    /** What a screen that is up to date sends; the state is the test's own claim. */
    private int seen(long id, String state) {
        if (!status(id).equals(state)) {
            throw new AssertionError("It is " + status(id) + ", not " + state);
        }
        return version(id);
    }

    public String status(long id) {
        return jdbc.queryForObject("SELECT status FROM appointment WHERE id = ?", String.class, id);
    }

    public int rows(long clinic) {
        return jdbc.queryForObject("SELECT count(*) FROM appointment WHERE facility_id = ?", Integer.class, clinic);
    }

    /** What the access log holds of this file, oldest first. */
    public List<String> logged(long patient) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? ORDER BY id", String.class, patient);
    }
}
