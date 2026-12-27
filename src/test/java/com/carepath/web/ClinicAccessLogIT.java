package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static com.carepath.support.TestAuthentication.staff;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** The administrator reads who opened or changed a file, by its number (AAL-1 to AAL-7). */
@AutoConfigureMockMvc
class ClinicAccessLogIT extends IntegrationTest {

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
    JwtService jwt;

    private static final String LOG = "/api/v1/clinic/access-log";
    private static final long FILE_NO = 501;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private VisitFixtures visits;
    private long clinic;
    private Member admin;
    private Member doctor;
    private Member nurse;
    private long patient;
    private final Instant base = Instant.parse("2026-11-01T08:00:00.123456Z");

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        doctor = staff.active(clinic, StaffType.DOCTOR);
        nurse = staff.active(clinic, StaffType.NURSE);
        jdbc.update("UPDATE app_user SET full_name = 'Dr Hany' WHERE id = ?", doctor.userId());
        jdbc.update("UPDATE app_user SET full_name = 'Nurse Salma' WHERE id = ?", nurse.userId());
        patient = patients.insert(clinic, FILE_NO, "Logged Patient", "01001234567", "F");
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
        assertThat(newest.path("action").asString()).isEqualTo("UPDATE_PATIENT");
        assertThat(newest.path("actor_name").asString()).isEqualTo("Dr Hany");
        assertThat(newest.path("actor_staff_types").asString()).isEqualTo("DOCTOR,NURSE");
        assertThat(OffsetDateTime.parse(newest.path("at").asString()).toInstant()).isEqualTo(base.plusSeconds(120));
        assertThat(page.path("items").get(1).path("actor_name").asString()).isEqualTo("Nurse Salma");
        assertThat(page.path("items").get(2).path("action").asString()).isEqualTo("REGISTER_PATIENT");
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
            page.path("items").forEach(item -> seen.add(item.path("action").asString()));
            JsonNode next = page.path("next_cursor");
            cursor = next.isMissingNode() || next.isNull() ? null : next.asString();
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

    /** A number only another clinic has answers exactly as one nobody has. */
    @Test
    void accessLog_ofAnotherClinicsPatient_is404() throws Exception {
        long otherClinic = staff.verifiedClinic();
        long theirs = patients.insert(otherClinic, 77, "Not Yours", "01001110010", "M");
        jdbc.update("INSERT INTO access_log (facility_id, patient_id, action) VALUES (?, ?, 'VIEW_PROFILE')",
                otherClinic, theirs);

        List<JsonNode> answers = new ArrayList<>();
        for (String number : List.of("77", "78")) {
            ObjectNode answer = (ObjectNode) json(ask(admin.auth(), Map.of("file_no", number))
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString());
            answer.remove("timestamp");
            answers.add(answer);
        }
        assertThat(answers.getFirst()).isEqualTo(answers.getLast());
        assertThat(answers.getFirst().path("code").asString()).isEqualTo("PATIENT_NOT_FOUND");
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
    void onlyAnAdministrator_reads() throws Exception {
        Map<String, String> file = Map.of("file_no", "" + FILE_NO);
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        String patientToken = jwt.issuePatient(portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash"), 0);
        for (RequestPostProcessor other : List.of(doctor.auth(), nurse.auth(), desk.auth(), platformAdmin(1))) {
            ask(other, file).andExpect(status().isForbidden());
        }
        // The patient realm's token is no token at all here (JwtRealmIsolationIT).
        ask(bearer(patientToken), file).andExpect(status().isUnauthorized());
        mockMvc.perform(get(LOG).param("file_no", "" + FILE_NO)).andExpect(status().isUnauthorized());

        ask(staff(admin.userId(), admin.personId(), clinic, StaffType.ADMIN, StaffType.DOCTOR), file)
                .andExpect(status().isOk());
        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", clinic);
        ask(admin.auth(), file).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }

    // ------------------------------------------------------------------ the two lists

    @Test
    void byDefault_onlyWhatThePatientSees() throws Exception {
        row(doctor, "DOCTOR", "VIEW_PROFILE", base);
        row(nurse, "NURSE", "SEARCH_RESULT_SHOWN", base.plusSeconds(1));
        jdbc.update("INSERT INTO access_log (facility_id, actor_type, patient_account_id, patient_id, action, "
                + "\"timestamp\") VALUES (?, 'PATIENT', 9, ?, 'PORTAL_VIEW_HISTORY', ?)",
                clinic, patient, base.plusSeconds(2).atOffset(ZoneOffset.UTC));

        assertThat(actions(Map.of())).containsExactly("VIEW_PROFILE");
        assertThat(actions(Map.of("everything", "true")))
                .containsExactly("PORTAL_VIEW_HISTORY", "SEARCH_RESULT_SHOWN", "VIEW_PROFILE");
    }

    /** The patient tells the clinic a time, so the administrator must find that very line. */
    @Test
    void theDefaultList_hasThePatientsLines() throws Exception {
        long mona = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234599");
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        String token = jwt.issuePatient(portal.activeAccount(doctor, mona, PortalFixtures.email(), "hash"), 0);
        visits.get(nurse.auth(), "/api/v1/patients/" + mona).andExpect(status().isOk());
        visits.record(doctor.auth(), mona, "Flu");
        visits.get(doctor.auth(), "/api/v1/patients/search?q=Mona&phone=01001234599").andExpect(status().isOk());

        JsonNode theirs = json(mockMvc.perform(get("/api/v1/portal/access-log").with(bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
        JsonNode ours = log(Map.of("file_no", "" + fileNo(mona))).path("items");

        assertThat(ours).hasSize(3);
        assertThat(ours).extracting(line -> line.path("at").asString())
                .containsExactlyElementsOf(theirs.findValuesAsString("at"));
        assertThat(ours).extracting(line -> line.path("action").asString())
                .containsExactly("CREATE_VISIT", "VIEW_PROFILE", "REGISTER_PATIENT");
    }

    /** The patient sees both files as one list; the administrator finds each line in one of the two. */
    @Test
    void theTwoLinkedFiles_haveThePatientsLinesBetweenThem() throws Exception {
        long mona = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234599");
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        String token = jwt.issuePatient(portal.activeAccount(doctor, mona, PortalFixtures.email(), "hash"), 0);
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", mona))
                .andExpect(status().isOk());
        visits.get(doctor.auth(), "/api/v1/patients/" + mona + "/visits").andExpect(status().isOk());
        visits.get(nurse.auth(), "/api/v1/patients/" + emergency).andExpect(status().isOk());

        Set<String> ours = new TreeSet<>(log(Map.of("file_no", "" + fileNo(mona))).path("items").findValuesAsString("at"));
        ours.addAll(log(Map.of("file_no", "" + fileNo(emergency))).path("items").findValuesAsString("at"));

        JsonNode theirs = json(mockMvc.perform(get("/api/v1/portal/access-log").with(bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
        assertThat(theirs).hasSizeGreaterThan(3);
        assertThat(ours).containsExactlyInAnyOrderElementsOf(theirs.findValuesAsString("at"));
    }

    @Test
    void pagesOfTheDefaultList_stepOverSearches() throws Exception {
        for (int i = 0; i < 24; i++) {
            row(doctor, "DOCTOR", i % 2 == 0 ? "VIEW_PROFILE" : "SEARCH_RESULT_SHOWN", base.plusSeconds(i));
        }
        List<Integer> sizes = new ArrayList<>();
        List<String> times = new ArrayList<>();
        Map<String, String> next = Map.of("size", "5");
        while (next != null) {
            JsonNode page = log(next);
            sizes.add(page.path("items").size());
            times.addAll(page.path("items").findValuesAsString("at"));
            next = page.hasNonNull("next_cursor")
                    ? Map.of("size", "5", "cursor", page.path("next_cursor").asString()) : null;
        }
        assertThat(sizes).containsExactly(5, 5, 2);
        assertThat(times).doesNotHaveDuplicates().hasSize(12);
    }

    // ------------------------------------------------------------------ a day

    @Test
    void aDay_isThatDayInCairoAndEarlier() throws Exception {
        rowsAt("2026-12-22T21:59:59Z", "2026-12-22T22:00:00Z", "2026-12-23T21:59:59.999999Z", "2026-12-23T22:00:00Z");

        assertThat(times("2026-12-22")).containsExactly("2026-12-22T21:59:59Z");
        assertThat(times("2026-12-23"))
                .containsExactly("2026-12-23T21:59:59.999999Z", "2026-12-22T22:00:00Z", "2026-12-22T21:59:59Z");
    }

    /** Egypt's clocks go forward at the start of 24 April 2026, so that day is an hour short. */
    @Test
    void aDayTheClockChanges_endsAtItsOwnMidnight() throws Exception {
        rowsAt("2026-04-23T21:59:59Z", "2026-04-23T22:00:00Z", "2026-04-24T20:59:59Z", "2026-04-24T21:00:00Z");

        assertThat(times("2026-04-23")).containsExactly("2026-04-23T21:59:59Z");
        assertThat(times("2026-04-24"))
                .containsExactly("2026-04-24T20:59:59Z", "2026-04-23T22:00:00Z", "2026-04-23T21:59:59Z");
    }

    /** And back at the end of 29 October 2026, so that day has one hour twice. */
    @Test
    void aDayTheClockGoesBack_keepsItsRepeatedHour() throws Exception {
        rowsAt("2026-10-29T20:30:00Z", "2026-10-29T21:30:00Z", "2026-10-29T22:00:00Z");

        assertThat(times("2026-10-29")).containsExactly("2026-10-29T21:30:00Z", "2026-10-29T20:30:00Z");
    }

    @Test
    void theCursorGoesOnFromTheDay() throws Exception {
        rowsAt("2026-12-23T08:00:00Z", "2026-12-23T09:00:00Z", "2026-12-23T10:00:00Z",
                "2026-12-24T08:00:00Z", "2026-12-24T09:00:00Z", "2026-12-24T10:00:00Z");

        JsonNode first = log(Map.of("size", "2", "day", "2026-12-23"));
        JsonNode second = log(Map.of("size", "2", "cursor", first.path("next_cursor").asString()));

        assertThat(first.path("items").findValuesAsString("at"))
                .containsExactly("2026-12-23T10:00:00Z", "2026-12-23T09:00:00Z");
        assertThat(second.path("items").findValuesAsString("at")).containsExactly("2026-12-23T08:00:00Z");
        assertThat(second.hasNonNull("next_cursor")).isFalse();
    }

    // ------------------------------------------------------------------ files and answers

    @Test
    void linkedFiles_areNamedBothWays() throws Exception {
        long main = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234599");
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        String files = "/api/v1/patients/" + emergency;
        visits.post(doctor.auth(), files + "/link", Map.of("main_patient_id", main)).andExpect(status().isOk());

        JsonNode ofMain = log(Map.of("file_no", "" + fileNo(main)));
        assertThat(ofMain.path("file_no").asLong()).isEqualTo(fileNo(main));
        assertThat(ofMain.path("linked_files")).extracting(JsonNode::asLong).containsExactly(fileNo(emergency));
        assertThat(ofMain.has("linked_to")).isFalse();
        JsonNode ofEmergency = log(Map.of("file_no", "" + fileNo(emergency)));
        assertThat(ofEmergency.path("linked_to").asLong()).isEqualTo(fileNo(main));
        assertThat(ofEmergency.path("linked_files").isArray()).isTrue();
        assertThat(ofEmergency.path("linked_files")).isEmpty();

        visits.post(doctor.auth(), files + "/unlink", Map.of()).andExpect(status().isOk());
        assertThat(log(Map.of("file_no", "" + fileNo(main))).path("linked_files")).isEmpty();
        assertThat(log(Map.of("file_no", "" + fileNo(emergency))).has("linked_to")).isFalse();
    }

    @Test
    void badDayOrNumber_is400() throws Exception {
        String file = "" + FILE_NO;
        refused(Map.of("file_no", file, "day", "nonsense"), "INVALID_PARAMETER");
        refused(Map.of("file_no", "abc"), "INVALID_PARAMETER");
        refused(Map.of("day", "2026-12-23"), "MISSING_PARAMETER");
        for (String day : List.of("1999-12-31", "3000-01-01", "+999999999-12-31")) {
            refused(Map.of("file_no", file, "day", day), "INVALID_PAGINATION");
        }
        ask(admin.auth(), Map.of("file_no", file, "day", "2000-01-01")).andExpect(status().isOk());
        ask(admin.auth(), Map.of("file_no", file, "day", "2999-12-31")).andExpect(status().isOk());
    }

    @Test
    void theAnswer_namesNoPatient() throws Exception {
        row(doctor, "DOCTOR", "VIEW_PROFILE", base);

        String body = ask(admin.auth(), Map.of("file_no", "" + FILE_NO)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("Logged Patient", "01001234567");
        List<String> fields = new ArrayList<>();
        json(body).path("items").get(0).propertyNames().forEach(fields::add);
        assertThat(fields)
                .containsExactlyInAnyOrder("at", "actor_type", "action", "actor_name", "actor_staff_types");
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
        var request = get(LOG).param("file_no", "" + FILE_NO).param("everything", "true").with(admin.auth());
        if (cursor != null) {
            request.param("cursor", cursor);
        }
        if (size != null) {
            request.param("size", size.toString());
        }
        return mockMvc.perform(request);
    }

    private ResultActions ask(RequestPostProcessor auth, Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder request = get(LOG).with(auth);
        params.forEach(request::param);
        return mockMvc.perform(request);
    }

    /** What the administrator reads, of {@link #FILE_NO} unless {@code params} name another file. */
    private JsonNode log(Map<String, String> params) throws Exception {
        Map<String, String> all = new HashMap<>(params);
        all.putIfAbsent("file_no", "" + FILE_NO);
        return json(ask(admin.auth(), all).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private List<String> actions(Map<String, String> params) throws Exception {
        return log(params).path("items").findValuesAsString("action");
    }

    private List<String> times(String day) throws Exception {
        return log(Map.of("day", day)).path("items").findValuesAsString("at");
    }

    private void refused(Map<String, String> params, String code) throws Exception {
        ask(admin.auth(), params).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code));
    }

    private void rowsAt(String... times) {
        for (String at : times) {
            row(doctor, "DOCTOR", "VIEW_PROFILE", Instant.parse(at));
        }
    }

    private long fileNo(long patientId) {
        return jdbc.queryForObject("SELECT file_no FROM patient WHERE id = ?", Long.class, patientId);
    }

    private static RequestPostProcessor bearer(String token) {
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }

    private JsonNode json(String body) {
        try {
            return mapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
