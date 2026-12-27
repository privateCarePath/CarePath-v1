package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.service.KeysetCursor;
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

/** The patient reads who opened their record: what a line says, and whose lines they get. */
@AutoConfigureMockMvc
class PortalAccessLogIT extends IntegrationTest {

    private static final String LOG = "/api/v1/portal/access-log";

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

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private VisitFixtures visits;
    private long clinic;
    private Member doctor;
    private Member admin;
    /** Inserted by SQL, so their log starts empty. */
    private long patient;
    private long account;
    private String token;
    private final Instant base = Instant.parse("2026-11-01T08:00:00.123456Z");

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        admin = staff.active(clinic, StaffType.ADMIN);
        patient = patients.insert(clinic, 501, "Mona Ali", "01001234567", "F");
        account = portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash");
        token = jwt.issuePatient(account, 0);
    }

    // ------------------------------------------------------------------ what a line says

    @Test
    void aLine_hasTimeClinicJobsAndGroup_andNothingElse() throws Exception {
        jdbc.update("UPDATE app_user SET full_name = 'Dr Hany' WHERE id = ?", doctor.userId());
        row(doctor, patient, "DOCTOR,NURSE", "VIEW_PROFILE", base);

        String body = page(null, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode line = mapper.readTree(body).path("items").get(0);
        List<String> fields = new ArrayList<>();
        line.propertyNames().forEach(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("at", "clinic", "roles", "activity");
        assertThat(OffsetDateTime.parse(line.path("at").asString()).toInstant()).isEqualTo(base);
        assertThat(line.path("clinic").asString()).isEqualTo(clinicName(clinic));
        assertThat(line.path("roles")).extracting(JsonNode::asString).containsExactly("DOCTOR", "NURSE");
        assertThat(line.path("activity").asString()).isEqualTo("FILE");
        assertThat(body).doesNotContain("Hany", "VIEW_PROFILE");
    }

    @Test
    void noJobRecorded_isAnEmptyList() throws Exception {
        row(doctor, patient, null, "VIEW_PROFILE", base);

        assertThat(lines()).singleElement().satisfies(line -> {
            assertThat(line.path("roles").isArray()).isTrue();
            assertThat(line.path("roles")).isEmpty();
        });
    }

    /** Recording, correcting and withdrawing a visit the doctor hid must not tell the patient it exists. */
    @Test
    void aHiddenVisit_looksLikeReadingTheHistory() throws Exception {
        visits.get(doctor.auth(), "/api/v1/patients/" + patient + "/visits").andExpect(status().isOk());
        JsonNode reading = withoutTime(lines().getFirst());

        long hidden = portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits",
                Map.of("diagnosis", "Private", "patient_visible", false)).andExpect(status().isCreated()))
                .path("id").asLong();
        visits.post(doctor.auth(), "/api/v1/visits/" + hidden + "/amend",
                Map.of("diagnosis", "Private B", "amendment_reason", "Lab")).andExpect(status().isCreated());
        visits.post(admin.auth(), "/api/v1/visits/" + hidden + "/void", Map.of("reason", "Entered by mistake"))
                .andExpect(status().isOk());

        List<JsonNode> lines = lines();
        assertThat(lines).hasSize(4);
        assertThat(withoutTime(lines.get(1))).isEqualTo(reading);
        assertThat(withoutTime(lines.get(2))).isEqualTo(reading);
        ObjectNode withdrawn = withoutTime(lines.get(0));
        assertThat(withdrawn.remove("roles")).extracting(JsonNode::asString).containsExactly("ADMIN");
        ObjectNode readingWithoutRoles = (ObjectNode) reading.deepCopy();
        readingWithoutRoles.remove("roles");
        assertThat(withdrawn).isEqualTo(readingWithoutRoles);
    }

    // ------------------------------------------------------------------ whose lines

    @Test
    void linesFromBeforeTheAccount_show() throws Exception {
        row(doctor, patient, "DOCTOR", "REGISTER_PATIENT", Instant.parse("2020-01-01T08:00:00Z"));

        assertThat(lines()).singleElement()
                .satisfies(line -> assertThat(line.path("activity").asString()).isEqualTo("REGISTERED"));
    }

    @Test
    void onlyLinkedFiles_show() throws Exception {
        long stranger = patients.insert(clinic, 502, "Sara Omar", "01001234599", "F");
        row(doctor, stranger, "DOCTOR", "VIEW_PROFILE", base);
        Member unlinked = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        long left = fileOfTheSamePerson(unlinked.facilityId());
        portal.link(account, left, unlinked);
        jdbc.update("UPDATE patient_account_link SET unlinked_at = now(), unlink_reason = 'Left' WHERE patient_id = ?",
                left);
        row(unlinked, left, "DOCTOR", "VIEW_PROFILE", base);
        Member never = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        row(never, fileOfTheSamePerson(never.facilityId()), "DOCTOR", "VIEW_PROFILE", base);

        assertThat(lines()).isEmpty();

        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base);
        assertThat(lines()).hasSize(1);
    }

    @Test
    void aSuspendedClinic_stays() throws Exception {
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base);
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", clinic);

        assertThat(lines()).hasSize(1);
    }

    /** One read of the history writes a row on the main file and one on the emergency file. */
    @Test
    void anEmergencyFile_showsOnce() throws Exception {
        long main = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        String mainToken = jwt.issuePatient(portal.activeAccount(doctor, main, PortalFixtures.email(), "hash"), 0);
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        assertThat(activities(mainToken)).containsExactly("REGISTERED");

        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());
        assertThat(activities(mainToken)).containsExactly("FILES_LINKED", "REGISTERED", "REGISTERED");

        visits.get(doctor.auth(), "/api/v1/patients/" + main + "/visits").andExpect(status().isOk());
        assertThat(portal.auditRows(emergency, "VIEW_VISIT_HISTORY")).isOne();
        assertThat(activities(mainToken)).containsExactly("VISITS", "FILES_LINKED", "REGISTERED", "REGISTERED");

        visits.get(doctor.auth(), "/api/v1/patients/" + emergency).andExpect(status().isOk());
        assertThat(activities(mainToken))
                .containsExactly("FILE", "VISITS", "FILES_LINKED", "REGISTERED", "REGISTERED");

        visits.post(doctor.auth(), "/api/v1/patients/" + emergency + "/unlink", Map.of()).andExpect(status().isOk());
        assertThat(activities(mainToken)).containsExactly("FILES_LINKED", "VISITS", "FILES_LINKED", "REGISTERED");
    }

    /** The first link and its undo were about the other patient's file, and say nothing to this one. */
    @Test
    void anEmergencyFileLinkedToTheWrongPatientFirst_showsOnlyTheRightLink() throws Exception {
        long wrong = patients.register(doctor.auth(), PatientFixtures.nationalId(1975), "Sara Omar", "01001234599");
        long main = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        String mainToken = jwt.issuePatient(portal.activeAccount(doctor, main, PortalFixtures.email(), "hash"), 0);
        long emergency = patients.openWithoutId(doctor.auth(), Map.of());
        String files = "/api/v1/patients/" + emergency;
        visits.post(doctor.auth(), files + "/link", Map.of("main_patient_id", wrong)).andExpect(status().isOk());
        visits.post(doctor.auth(), files + "/unlink", Map.of()).andExpect(status().isOk());
        visits.post(doctor.auth(), files + "/link", Map.of("main_patient_id", main)).andExpect(status().isOk());

        assertThat(activities(mainToken)).containsExactly("FILES_LINKED", "REGISTERED", "REGISTERED");
    }

    @Test
    void searchesAndOwnReads_areLeftOut() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        assertThat(lines()).hasSize(1);

        visits.get(doctor.auth(), "/api/v1/patients/search?q=Mona&phone=01001234567").andExpect(status().isOk());
        assertThat(portal.auditRows(patient, "SEARCH_RESULT_SHOWN")).isOne();
        for (String path : List.of("/api/v1/portal/visits", "/api/v1/portal/visits/" + visit,
                "/api/v1/portal/history.pdf")) {
            mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/confirm").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated());

        assertThat(lines()).hasSize(1);
    }

    @Test
    void noLinkedClinic_isAnEmptyPage() throws Exception {
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base);
        portal.remove(admin, patient, "Asked to leave").andExpect(status().is2xxSuccessful());

        page(null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.next_cursor").doesNotExist());
    }

    @Test
    void staffAndOperators_areRefused() throws Exception {
        mockMvc.perform(get(LOG).with(doctor.auth())).andExpect(status().isForbidden());
        mockMvc.perform(get(LOG).with(admin.auth())).andExpect(status().isForbidden());
        mockMvc.perform(get(LOG).with(platformAdmin(1L))).andExpect(status().isForbidden());
        mockMvc.perform(get(LOG)).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ pages

    @Test
    void pagesHaveNoGapAndNoRepeat() throws Exception {
        Member second = secondClinic();
        long file = fileAt(second);
        // 31 lines at two clinics; three share one instant and lie across the first page's end.
        for (int i = 0; i < 31; i++) {
            Instant at = i >= 19 && i <= 21 ? base.plusSeconds(19) : base.plusSeconds(i);
            row(i % 2 == 0 ? doctor : second, i % 2 == 0 ? patient : file, "DOCTOR", "VIEW_PROFILE", at);
        }
        List<String> expected = jdbc.query("SELECT f.name, a.\"timestamp\" FROM access_log a "
                        + "JOIN facility f ON f.id = a.facility_id WHERE a.patient_id IN (?, ?) "
                        + "ORDER BY a.\"timestamp\" DESC, a.id DESC",
                (rs, i) -> rs.getString(1) + rs.getObject(2, OffsetDateTime.class).toInstant(), patient, file);

        List<String> seen = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = portal.json(page(cursor, 10).andExpect(status().isOk()));
            sizes.add(page.path("items").size());
            page.path("items").forEach(line -> seen.add(key(line)));
            cursor = page.path("next_cursor").asString(null);
        } while (cursor != null);

        assertThat(sizes).containsExactly(10, 10, 10, 1);
        assertThat(seen).isEqualTo(expected);
    }

    /** Review Focus 2. */
    @Test
    void aNewLineBetweenPages_changesNothingBelow() throws Exception {
        for (int i = 0; i < 4; i++) {
            row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(i));
        }
        JsonNode first = portal.json(page(null, 2));
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(60));
        JsonNode second = portal.json(page(first.path("next_cursor").asString(), 2));

        List<Instant> times = new ArrayList<>();
        first.path("items").forEach(line -> times.add(at(line)));
        second.path("items").forEach(line -> times.add(at(line)));
        assertThat(times).containsExactly(base.plusSeconds(3), base.plusSeconds(2), base.plusSeconds(1), base);
    }

    /** Review Focus 1. */
    @Test
    void accessRemovedBetweenPages_leavesThatClinicOut() throws Exception {
        Member second = secondClinic();
        long file = fileAt(second);
        for (int i = 0; i < 6; i++) {
            row(i % 2 == 0 ? doctor : second, i % 2 == 0 ? patient : file, "DOCTOR", "VIEW_PROFILE",
                    base.plusSeconds(i));
        }
        JsonNode first = portal.json(page(null, 2));
        Member theirAdmin = staff.active(second.facilityId(), StaffType.ADMIN);
        portal.remove(theirAdmin, file, "Asked to leave").andExpect(status().is2xxSuccessful());

        JsonNode next = portal.json(page(first.path("next_cursor").asString(), 10).andExpect(status().isOk()));

        assertThat(next.path("items")).extracting(line -> line.path("clinic").asString())
                .containsExactly(clinicName(clinic), clinicName(clinic));
    }

    @Test
    void badPaging_is400_andAPageHolds25() throws Exception {
        for (ResultActions answer : List.of(page(null, 0), page(null, 101), page("not*base64", null))) {
            answer.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
        for (int i = 0; i < 30; i++) {
            row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(i));
        }
        page(null, null).andExpect(jsonPath("$.items.length()").value(25))
                .andExpect(jsonPath("$.next_cursor").isString());
        page(null, 100).andExpect(jsonPath("$.items.length()").value(30));
    }

    /** The log row's id would show how busy the platform is, and hint at which lines were writes (PAL-5). */
    @Test
    void theCursorTellsThePatientNothing_andServesOnlyTheirAccount() throws Exception {
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base);
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base.plusSeconds(1));
        String cursor = portal.json(page(null, 1).andExpect(status().isOk())).path("next_cursor").asString();

        byte[] raw = Base64.getUrlDecoder().decode(cursor);
        assertThat(new String(raw, StandardCharsets.ISO_8859_1)).doesNotContain("v1:", "" + base.getEpochSecond());
        page(cursor, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));

        String plain = new KeysetCursor(base.plusSeconds(1).atOffset(ZoneOffset.UTC), Long.MAX_VALUE).encode();
        long stranger = patients.insert(clinic, 502, "Sara Omar", "01001234599", "F");
        String other = jwt.issuePatient(portal.activeAccount(doctor, stranger, PortalFixtures.email(), "hash"), 0);
        for (ResultActions answer : List.of(page(plain, 1), page(other, cursor, 1))) {
            answer.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
    }

    @Test
    void readingIt_writesNoRow() throws Exception {
        row(doctor, patient, "DOCTOR", "VIEW_PROFILE", base);

        lines();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ? "
                + "OR patient_account_id = ?", Integer.class, patient, account)).isOne();
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions page(String cursor, Integer size) throws Exception {
        return page(token, cursor, size);
    }

    private ResultActions page(String bearer, String cursor, Integer size) throws Exception {
        var request = get(LOG).header("Authorization", "Bearer " + bearer);
        if (cursor != null) {
            request.param("cursor", cursor);
        }
        if (size != null) {
            request.param("size", size.toString());
        }
        return mockMvc.perform(request);
    }

    private List<JsonNode> lines() throws Exception {
        List<JsonNode> lines = new ArrayList<>();
        portal.json(page(null, 100).andExpect(status().isOk())).path("items").forEach(lines::add);
        return lines;
    }

    private List<String> activities(String bearer) throws Exception {
        List<String> found = new ArrayList<>();
        portal.json(page(bearer, null, 100).andExpect(status().isOk())).path("items")
                .forEach(line -> found.add(line.path("activity").asString()));
        return found;
    }

    private static ObjectNode withoutTime(JsonNode line) {
        ObjectNode copy = (ObjectNode) line.deepCopy();
        copy.remove("at");
        return copy;
    }

    private static Instant at(JsonNode line) {
        return OffsetDateTime.parse(line.path("at").asString()).toInstant();
    }

    private static String key(JsonNode line) {
        return line.path("clinic").asString() + at(line);
    }

    private String clinicName(long facilityId) {
        return jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, facilityId);
    }

    private Member secondClinic() {
        long id = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = 'Second Clinic' WHERE id = ?", id);
        return staff.active(id, StaffType.DOCTOR);
    }

    /** The patient's file at this member's clinic, linked to the account. */
    private long fileAt(Member member) {
        long file = fileOfTheSamePerson(member.facilityId());
        portal.link(account, file, member);
        return file;
    }

    private long fileOfTheSamePerson(long facilityId) {
        long file = patients.insert(facilityId, 501, "Mona Ali", "01001234567", "F");
        jdbc.update("UPDATE patient SET person_id = ? WHERE id = ?", portal.personOf(patient), file);
        return file;
    }

    private void row(Member actor, long patientId, String staffTypes, String action, Instant at) {
        jdbc.update("""
                INSERT INTO access_log (facility_id, user_id, actor_staff_types, patient_id, person_id, action,
                                        "timestamp")
                VALUES (?, ?, ?, ?, ?, ?, ?)""", actor.facilityId(), actor.userId(), staffTypes, patientId,
                portal.personOf(patientId), action, at.atOffset(ZoneOffset.UTC));
    }
}
