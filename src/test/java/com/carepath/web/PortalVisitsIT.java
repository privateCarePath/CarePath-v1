package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.portal.PortalVisitService;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.RateLimiter;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A signed-in patient reads their own visits, from the clinics linked to their account (POR-9 to POR-12). */
@AutoConfigureMockMvc
class PortalVisitsIT extends IntegrationTest {

    private static final String LIST = "/api/v1/portal/visits";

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
    @Autowired
    PortalVisitService portalVisits;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private VisitFixtures visits;
    private Member doctorA;
    private Member doctorB;
    private long atA;
    private long atB;
    private long account;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        doctorA = doctor("Zamalek Clinic", "Dr Hany", "Cardiology");
        doctorB = doctor("Alexandria Clinic", "Dr Salma", "Dermatology");
        String card = PatientFixtures.nationalId(1980);
        atA = register(doctorA, card);
        atB = register(doctorB, card);
        account = portal.activeAccount(doctorA, atA, PortalFixtures.email(), "hash");
        token = jwt.issuePatient(account, 0);
    }

    @Test
    void visits_comeFromEveryLinkedClinic_newestFirst() throws Exception {
        portal.link(account, atB, doctorB);
        long older = record(doctorA, atA, Map.of("diagnosis", "Hypertension", "notes", "Less salt",
                "visit_datetime", "2026-11-01T09:00:00Z"));
        long newer = record(doctorB, atB, Map.of("diagnosis", "Eczema", "visit_datetime", "2026-11-20T09:00:00Z"));

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));

        assertThat(ids(list)).containsExactly(newer, older);
        JsonNode first = list.get(0);
        assertThat(first.path("clinic").asString()).isEqualTo("Alexandria Clinic");
        assertThat(first.path("doctor_name").asString()).isEqualTo("Dr Salma");
        assertThat(first.path("doctor_specialty").asString()).isEqualTo("Dermatology");
        assertThat(first.path("diagnosis").asString()).isEqualTo("Eczema");
        assertThat(first.path("visit_datetime").asString()).isEqualTo("2026-11-20T09:00:00Z");
        assertThat(first.path("has_notes").asBoolean()).isFalse();
        assertThat(first.path("corrections")).isEmpty();
        assertThat(list.get(1).path("has_notes").asBoolean()).isTrue();
        assertThat(list.toString()).doesNotContain("Less salt").doesNotContain("\"notes\"")
                .doesNotContain("patient_id").doesNotContain("doctor_id").doesNotContain("patient_visible");
    }

    @Test
    void corrections_nestUnderTheirVisit_withTheReason() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long correction = amend(visit, "Bronchitis", "X-ray came back");

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));
        assertThat(ids(list)).containsExactly(visit);
        JsonNode nested = list.get(0).path("corrections");
        assertThat(ids(nested)).containsExactly(correction);
        assertThat(nested.get(0).path("reason").asString()).isEqualTo("X-ray came back");
        assertThat(nested.get(0).path("diagnosis").asString()).isEqualTo("Bronchitis");
        assertThat(nested.get(0).path("doctor_name").asString()).isEqualTo("Dr Hany");
        assertThat(nested.get(0).path("has_notes").asBoolean()).isTrue();
        assertThat(list.toString()).doesNotContain("Rest for a week");
        read(LIST + "/" + correction).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
    }

    @Test
    void aCorrectionOfAVoidedVisit_standsAlone_withItsReason() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        voidVisit(visit);

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));
        assertThat(ids(list)).containsExactly(correction);
        assertThat(list.get(0).path("correction_reason").asString()).isEqualTo("X-ray came back");
        read(LIST + "/" + correction).andExpect(status().isOk())
                .andExpect(jsonPath("$.notes").value("Rest for a week"));
    }

    @Test
    void voidedAndHiddenVisits_areLeftOut_andAre404ById() throws Exception {
        long voided = visits.record(doctorA.auth(), atA, "Entered on the wrong file");
        voidVisit(voided);
        long hidden = record(doctorA, atA, Map.of("diagnosis", "Kept from the patient", "patient_visible", false));
        long hiddenCorrection = amend(hidden, "Still kept", "Typo");

        assertThat(portal.json(read(LIST).andExpect(status().isOk()))).isEmpty();
        for (long id : new long[] {voided, hidden, hiddenCorrection}) {
            read(LIST + "/" + id).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
        }
    }

    /** What another clinic treats can itself be health information, so an unlinked one leaves no trace. */
    @Test
    void aClinicThatIsNotLinked_showsNothing_andGetsNoAuditRow() throws Exception {
        long here = visits.record(doctorA.auth(), atA, "Flu");
        long there = visits.record(doctorB.auth(), atB, "Eczema");

        String body = read(LIST).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ids(mapper.readTree(body))).containsExactly(here);
        assertThat(body).doesNotContain("Alexandria").doesNotContain("Eczema");
        read(LIST + "/" + there).andExpect(status().isNotFound());
        assertThat(patientRows(atB)).isEmpty();
    }

    @Test
    void whenAClinicRemovesAccess_theNextReadLacksIt() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        read(LIST + "/" + visit).andExpect(status().isOk());
        portal.remove(staff.active(doctorA.facilityId(), StaffType.ADMIN), atA, "Asked to leave")
                .andExpect(status().isOk());

        // Signed in still, with nothing to read.
        read(LIST).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        read(LIST + "/" + visit).andExpect(status().isNotFound());
        read("/api/v1/portal/me").andExpect(status().isOk());
        assertThat(patientRows(atA)).containsExactly("PORTAL_VIEW_VISIT");
    }

    @Test
    void aSuspendedClinicsVisits_stay() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", doctorA.facilityId());
        assertThat(ids(portal.json(read(LIST).andExpect(status().isOk())))).containsExactly(visit);
        read(LIST + "/" + visit).andExpect(status().isOk());
    }

    @Test
    void aVisit_showsNotesDepartmentAndFullCorrections() throws Exception {
        long department = jdbc.queryForObject("INSERT INTO department (facility_id, name) VALUES (?, 'Heart unit') "
                + "RETURNING id", Long.class, doctorA.facilityId());
        jdbc.update("UPDATE app_user SET department_id = ? WHERE id = ?", department, doctorA.userId());
        long visit = record(doctorA, atA, Map.of("diagnosis", "Flu", "notes", "Drink water"));
        long correction = amend(visit, "Bronchitis", "X-ray came back");

        read(LIST + "/" + visit).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(visit))
                .andExpect(jsonPath("$.clinic").value("Zamalek Clinic"))
                .andExpect(jsonPath("$.department_name").value("Heart unit"))
                .andExpect(jsonPath("$.notes").value("Drink water"))
                .andExpect(jsonPath("$.correction_reason").doesNotExist())
                .andExpect(jsonPath("$.corrections[0].id").value(correction))
                .andExpect(jsonPath("$.corrections[0].notes").value("Rest for a week"))
                .andExpect(jsonPath("$.corrections[0].reason").value("X-ray came back"));
    }

    @Test
    void aVisitWithoutADiagnosis_hasNotes() throws Exception {
        record(doctorA, atA, Map.of("notes", "Follow-up only"));
        read(LIST).andExpect(jsonPath("$[0].diagnosis").doesNotExist())
                .andExpect(jsonPath("$[0].has_notes").value(true));
    }

    @Test
    void anotherPatientsVisit_is404() throws Exception {
        long stranger = register(doctorA, PatientFixtures.nationalId(1981));
        long visit = visits.record(doctorA.auth(), stranger, "Not Mona's");
        read(LIST + "/" + visit).andExpect(status().isNotFound());
        assertThat(portal.json(read(LIST))).isEmpty();
        assertThat(patientRows(stranger)).isEmpty();
    }

    @Test
    void readingTheList_writesOneRowPerLinkedFile_andAVisitOneAtItsClinic() throws Exception {
        portal.link(account, atB, doctorB);
        long visit = visits.record(doctorA.auth(), atA, "Flu");

        read(LIST).andExpect(status().isOk());
        assertThat(patientRows(atA)).containsExactly("PORTAL_VIEW_HISTORY");
        assertThat(patientRows(atB)).as("a file with no visits was read too").containsExactly("PORTAL_VIEW_HISTORY");

        read(LIST + "/" + visit).andExpect(status().isOk());
        read(LIST + "/999999999").andExpect(status().isNotFound());
        assertThat(patientRows(atA)).containsExactly("PORTAL_VIEW_HISTORY", "PORTAL_VIEW_VISIT");
        assertThat(patientRows(atB)).containsExactly("PORTAL_VIEW_HISTORY");
        assertThat(jdbc.queryForMap("SELECT facility_id, person_id, patient_account_id, user_id FROM access_log "
                + "WHERE patient_id = ? AND action = 'PORTAL_VIEW_VISIT'", atA))
                .containsEntry("facility_id", doctorA.facilityId()).containsEntry("person_id", portal.personOf(atA))
                .containsEntry("patient_account_id", account).containsEntry("user_id", null);
    }

    /** Each read adds log rows that can't be deleted, so one account can't fill the clinic's log with a script. */
    @Test
    void reads_areLimitedPerAccount_andARefusedOneLeavesNoRow() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        for (int i = 0; i < 15; i++) {
            read(LIST).andExpect(status().isOk());
            read(LIST + "/" + visit).andExpect(status().isOk());
        }

        read(LIST).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PORTAL_VISITS_RATE_LIMITED"));
        read(LIST + "/" + visit).andExpect(status().isTooManyRequests());
        assertThat(patientRows(atA)).hasSize(30);

        long other = register(doctorA, PatientFixtures.nationalId(1982));
        token = jwt.issuePatient(portal.activeAccount(doctorA, other, PortalFixtures.email(), "hash"), 0);
        read(LIST).andExpect(status().isOk());
    }

    /** A transaction holds a database connection, and a hung Redis would keep it from the staff's requests. */
    @Test
    void theAllowance_isSpentBeforeATransactionStarts() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        PortalVisitService service = AopTestUtils.getUltimateTargetObject(portalVisits);
        Object real = ReflectionTestUtils.getField(service, "readLimiter");
        List<Boolean> inTransaction = new ArrayList<>();
        ReflectionTestUtils.setField(service, "readLimiter", (RateLimiter) key ->
                inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive()));
        try {
            read(LIST).andExpect(status().isOk());
            read(LIST + "/" + visit).andExpect(status().isOk());
        } finally {
            ReflectionTestUtils.setField(service, "readLimiter", real);
        }

        assertThat(inTransaction).containsExactly(false, false);
    }

    @Test
    void aReview_showsUnderTheVersionItBelongsTo_withItsAnswers() throws Exception {
        long unreviewed = record(doctorA, atA, Map.of("diagnosis", "Sprain", "visit_datetime", "2026-11-01T09:00:00Z"));
        long visit = record(doctorA, atA, Map.of("diagnosis", "Flu", "visit_datetime", "2026-11-20T09:00:00Z"));
        dispute(visit, "OTHER", "Wrong dose");
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        confirm(correction);
        Member admin = staff.active(doctorA.facilityId(), StaffType.ADMIN);
        jdbc.update("UPDATE app_user SET full_name = 'Nadia Admin' WHERE id = ?", admin.userId());
        // The correction has written its own answer. This one is written after it and dated before it,
        // so the order comes from their time and not from their id.
        answer(visit, admin, "ADMIN", "REPLY", "We are checking", null, "2026-12-01T10:00:00Z");

        String listBody = read(LIST).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String visitBody = read(LIST + "/" + visit).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode list = mapper.readTree(listBody);
        assertThat(ids(list)).containsExactly(visit, unreviewed);
        assertThat(list.get(1).has("review")).isFalse();
        for (JsonNode entry : List.of(list.get(0), mapper.readTree(visitBody))) {
            assertThat(entry.path("withdrawn").asBoolean()).isFalse();
            JsonNode review = entry.path("review");
            assertThat(review.path("state").asString()).isEqualTo("DISPUTED");
            assertThat(review.path("reason").asString()).isEqualTo("OTHER");
            assertThat(review.path("detail").asString()).isEqualTo("Wrong dose");
            assertThat(review.path("reviewed_at").asString()).endsWith("Z");
            JsonNode answers = review.path("answers");
            assertThat(answers).hasSize(2);
            assertThat(answers.get(0).path("kind").asString()).isEqualTo("REPLY");
            assertThat(answers.get(0).path("body").asString()).isEqualTo("We are checking");
            assertThat(answers.get(0).path("created_at").asString()).isEqualTo("2026-12-01T10:00:00Z");
            assertThat(answers.get(1).path("kind").asString()).isEqualTo("CORRECTION");
            assertThat(answers.get(1).path("body").asString()).isEqualTo("X-ray came back");
            assertThat(answers.get(1).path("created_at").asString()).endsWith("Z");
            answers.forEach(a -> assertThat(a.propertyNames())
                    .containsExactlyInAnyOrder("kind", "body", "created_at"));
            JsonNode corrected = entry.path("corrections").get(0).path("review");
            assertThat(corrected.path("state").asString()).isEqualTo("CONFIRMED");
            assertThat(corrected.path("answers")).isEmpty();
        }
        assertThat(listBody + visitBody).doesNotContain("Nadia").doesNotContain("responding")
                .doesNotContain("responded");
    }

    @Test
    void aReportedAndVoidedVisit_leavesAWithdrawnLine_withoutClinicalText() throws Exception {
        long older = record(doctorA, atA, Map.of("diagnosis", "Sprain", "visit_datetime", "2026-11-01T09:00:00Z"));
        long withdrawn = record(doctorA, atA, Map.of("diagnosis", "Hypertension", "notes", "Less salt",
                "visit_datetime", "2026-11-10T09:00:00Z"));
        long newer = record(doctorA, atA, Map.of("diagnosis", "Eczema", "visit_datetime", "2026-11-20T09:00:00Z"));
        dispute(withdrawn, "I_DID_NOT_ATTEND", null);
        voidVisit(withdrawn, "Entered for another person");

        String listBody = read(LIST).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String visitBody = read(LIST + "/" + withdrawn).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode list = mapper.readTree(listBody);
        assertThat(ids(list)).containsExactly(newer, withdrawn, older);
        for (JsonNode entry : List.of(list.get(1), mapper.readTree(visitBody))) {
            assertThat(entry.path("withdrawn").asBoolean()).isTrue();
            assertThat(entry.path("clinic").asString()).isEqualTo("Zamalek Clinic");
            assertThat(entry.path("visit_datetime").asString()).isEqualTo("2026-11-10T09:00:00Z");
            assertThat(entry.has("diagnosis")).isFalse();
            assertThat(entry.has("notes")).isFalse();
            assertThat(entry.path("has_notes").asBoolean()).isFalse();
            assertThat(entry.path("review").path("reason").asString()).isEqualTo("I_DID_NOT_ATTEND");
            assertThat(entry.path("review").path("answers").get(0).path("body").asString())
                    .isEqualTo("Entered for another person");
        }
        assertThat(listBody + visitBody).doesNotContain("Hypertension").doesNotContain("Less salt");
        assertThat(patientRows(atA)).endsWith("PORTAL_VIEW_HISTORY", "PORTAL_VIEW_VISIT");
    }

    /** Withdrawn versions nest among themselves, and none of them shows what was written. */
    @Test
    void aWithdrawnCorrection_nestsUnderItsWithdrawnVisit_withoutItsReason() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        dispute(visit, "NOT_THIS_DOCTOR", null);
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        dispute(correction, "ATTENDED_BUT_CONTENT_WRONG", null);
        voidVisit(visit);
        voidVisit(correction);

        for (String path : List.of(LIST, LIST + "/" + visit)) {
            String body = read(path).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode entry = mapper.readTree(body);
            entry = entry.isArray() ? entry.get(0) : entry;
            JsonNode nested = entry.path("corrections").get(0);
            assertThat(nested.path("id").asLong()).isEqualTo(correction);
            assertThat(nested.path("has_notes").asBoolean()).isFalse();
            assertThat(nested.path("review").path("reason").asString()).isEqualTo("ATTENDED_BUT_CONTENT_WRONG");
            assertThat(body).doesNotContain("Flu").doesNotContain("Bronchitis").doesNotContain("Rest for a week")
                    .doesNotContain("X-ray came back");
        }
    }

    /** A correction's reason is what was written, so a withdrawn version leaves that answer out. */
    @Test
    void aWithdrawnVisit_leavesOutACorrectionsAnswer_andKeepsTheOthers() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        dispute(visit, "ATTENDED_BUT_CONTENT_WRONG", null);
        // Its own reason differs from the answer's: the correction still stands, so its reason shows.
        long correction = jdbc.queryForObject("""
                INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, diagnosis, amends_visit_id,
                                   amendment_reason)
                SELECT facility_id, patient_id, doctor_id, visit_datetime, 'Bronchitis', id, 'Typo'
                FROM visit WHERE id = ? RETURNING id""", Long.class, visit);
        answer(visit, doctorA, "DOCTOR", "CORRECTION", "X-ray came back", correction, "2026-12-01T10:00:00Z");
        answer(visit, doctorA, "DOCTOR", "REPLY", "We are checking", null, "2026-12-02T10:00:00Z");
        voidVisit(visit, "Entered for another person");

        for (String path : List.of(LIST, LIST + "/" + visit)) {
            String body = read(path).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode entry = mapper.readTree(body);
            entry = entry.isArray() ? entry(entry, visit) : entry;
            JsonNode answers = entry.path("review").path("answers");
            assertThat(answers).extracting(a -> a.path("kind").asString()).containsExactly("REPLY", "WITHDRAWAL");
            assertThat(body).doesNotContain("X-ray came back");
        }
    }

    /** REV-9: with the correction gone, its reason is gone too, and the next correction answers the report. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aVoidedCorrection_takesItsAnswerAway_andTheNextOneAnswers(boolean correctionReported) throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        dispute(visit, "ATTENDED_BUT_CONTENT_WRONG", null);
        long first = amend(visit, "Bronchitis", "X-ray came back");
        assertThat(answersRead(visit)).containsExactly("CORRECTION: X-ray came back");
        if (correctionReported) {
            dispute(first, "ATTENDED_BUT_CONTENT_WRONG", null);
        }
        voidVisit(first);

        assertThat(answersRead(visit)).isEmpty();
        for (String path : List.of(LIST, LIST + "/" + visit)) {
            assertThat(read(path).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                    .doesNotContain("X-ray came back");
        }

        amend(visit, "Pneumonia", "Second X-ray");

        assertThat(answersRead(visit)).containsExactly("CORRECTION: Second X-ray");
    }

    @Test
    void aVoidedCorrection_leavesTheRepliesToTheReport() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        dispute(visit, "ATTENDED_BUT_CONTENT_WRONG", null);
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        answer(visit, doctorA, "DOCTOR", "REPLY", "We are checking", null, "2026-12-02T10:00:00Z");
        voidVisit(correction);

        assertThat(answersRead(visit)).containsExactly("REPLY: We are checking");
    }

    @Test
    void aVoidedVisitNobodyReported_staysOut() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        voidVisit(visit);

        assertThat(portal.json(read(LIST).andExpect(status().isOk()))).isEmpty();
        read(LIST + "/" + visit).andExpect(status().isNotFound());
    }

    @Test
    void aConfirmedAndVoidedVisit_staysOut() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        confirm(visit);
        voidVisit(visit);

        assertThat(portal.json(read(LIST).andExpect(status().isOk()))).isEmpty();
        read(LIST + "/" + visit).andExpect(status().isNotFound());
    }

    @Test
    void aReportedCorrectionIsVoided_theOriginalStandsAgain() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        dispute(correction, "ATTENDED_BUT_CONTENT_WRONG", null);
        voidVisit(correction);

        String body = read(LIST).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode list = mapper.readTree(body);
        assertThat(ids(list)).containsExactlyInAnyOrder(visit, correction);
        JsonNode original = entry(list, visit);
        assertThat(original.path("withdrawn").asBoolean()).isFalse();
        assertThat(original.path("corrections")).isEmpty();
        assertThat(original.path("diagnosis").asString()).isEqualTo("Flu");
        JsonNode gone = entry(list, correction);
        assertThat(gone.path("withdrawn").asBoolean()).isTrue();
        assertThat(gone.has("correction_reason")).isFalse();
        assertThat(body).doesNotContain("Bronchitis").doesNotContain("X-ray came back");
        assertThat(gone.path("version_only").asBoolean()).isTrue();
        assertThat(original.path("version_only").asBoolean()).isFalse();
        confirm(visit);
    }

    /** The line then says that a version was withdrawn, not the visit. */
    @Test
    void aReportedOriginalIsVoided_andItsCorrectionStands_onlyTheVersionIsWithdrawn() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        dispute(visit, "ATTENDED_BUT_CONTENT_WRONG", null);
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        voidVisit(visit);

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));

        assertThat(entry(list, visit).path("version_only").asBoolean()).isTrue();
        assertThat(entry(list, correction).path("withdrawn").asBoolean()).isFalse();
        assertThat(portal.json(read(LIST + "/" + visit).andExpect(status().isOk())).path("version_only").asBoolean())
                .isTrue();
    }

    @Test
    void everyVersionIsVoided_andOnlyTheCorrectionWasReported_theVisitIsWithdrawn() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long correction = amend(visit, "Bronchitis", "X-ray came back");
        dispute(correction, "I_DID_NOT_ATTEND", null);
        voidVisit(correction);
        voidVisit(visit);
        // Another visit that stands says nothing about this one.
        visits.record(doctorA.auth(), atA, "Cough");

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));

        assertThat(entry(list, correction).path("withdrawn").asBoolean()).isTrue();
        assertThat(entry(list, correction).path("version_only").asBoolean()).isFalse();
    }

    /** REV-1's exception: a middle version voided on its own leaves two visits, and each can be reviewed. */
    @Test
    void aMiddleVersionVoidedUnreported_leavesTwoVisits_andEachCanBeConfirmed() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long middle = amend(visit, "Bronchitis", "X-ray came back");
        long last = amend(middle, "Pneumonia", "Second X-ray");
        voidVisit(middle);

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));

        assertThat(ids(list)).containsExactlyInAnyOrder(visit, last);
        list.forEach(entry -> assertThat(entry.path("corrections")).isEmpty());
        confirm(visit);
        confirm(last);
    }

    @Test
    void aMiddleVersionReportedAndVoided_isItsOwnWithdrawnLine() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Flu");
        long middle = amend(visit, "Bronchitis", "X-ray came back");
        dispute(middle, "ATTENDED_BUT_CONTENT_WRONG", null);
        long last = amend(middle, "Pneumonia", "Second X-ray");
        voidVisit(middle);

        JsonNode list = portal.json(read(LIST).andExpect(status().isOk()));

        assertThat(ids(list)).containsExactlyInAnyOrder(visit, middle, last);
        list.forEach(entry -> {
            assertThat(entry.path("corrections")).isEmpty();
            assertThat(entry.path("withdrawn").asBoolean()).isEqualTo(entry.path("id").asLong() == middle);
            assertThat(entry.path("version_only").asBoolean()).isEqualTo(entry.path("id").asLong() == middle);
        });
    }

    @Test
    void aRemovedClinic_takesItsReviewsAndWithdrawnVisitsAway() throws Exception {
        portal.link(account, atB, doctorB);
        long kept = visits.record(doctorB.auth(), atB, "Eczema");
        long reported = visits.record(doctorA.auth(), atA, "Flu");
        dispute(reported, "OTHER", "Never happened");
        long withdrawn = visits.record(doctorA.auth(), atA, "Cough");
        dispute(withdrawn, "I_DID_NOT_ATTEND", null);
        voidVisit(withdrawn, "Entered for another person");
        portal.remove(staff.active(doctorA.facilityId(), StaffType.ADMIN), atA, "Asked to leave")
                .andExpect(status().isOk());

        String body = read(LIST).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(ids(mapper.readTree(body))).containsExactly(kept);
        assertThat(body).doesNotContain("Never happened").doesNotContain("Entered for another person");
        read(LIST + "/" + reported).andExpect(status().isNotFound());
        read(LIST + "/" + withdrawn).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------

    private Member doctor(String clinicName, String name, String specialty) {
        long clinic = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", clinicName, clinic);
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        jdbc.update("UPDATE app_user SET full_name = ? WHERE id = ?", name, doctor.userId());
        jdbc.update("UPDATE staff_role SET specialty = ? WHERE id = ?", specialty, doctor.grantId());
        return doctor;
    }

    private long register(Member at, String card) throws Exception {
        return patients.register(staff.active(at.facilityId(), StaffType.RECEPTIONIST).auth(), card, "Mona Ali",
                "01001234567");
    }

    private long record(Member doctor, long patient, Map<String, Object> body) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits", body)
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
    }

    private long amend(long visit, String diagnosis, String reason) throws Exception {
        Map<String, Object> body = Map.of("diagnosis", diagnosis, "notes", "Rest for a week", "amendment_reason", reason);
        return portal.json(visits.post(doctorA.auth(), "/api/v1/visits/" + visit + "/amend", body)
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
    }

    private void voidVisit(long visit) throws Exception {
        voidVisit(visit, "Wrong file");
    }

    private void voidVisit(long visit, String reason) throws Exception {
        visits.post(staff.active(doctorA.facilityId(), StaffType.ADMIN).auth(), "/api/v1/visits/" + visit + "/void",
                Map.of("reason", reason)).andExpect(status().is2xxSuccessful());
    }

    private void confirm(long visit) throws Exception {
        mockMvc.perform(post(LIST + "/" + visit + "/confirm").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated());
    }

    private void dispute(long visit, String reason, String detail) throws Exception {
        var body = mapper.createObjectNode().put("reason", reason).put("detail", detail);
        mockMvc.perform(post(LIST + "/" + visit + "/dispute").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
    }

    /** An answer written straight to the table, so its kind and time can be chosen. */
    private void answer(long visit, Member by, String as, String kind, String body, Long correction, String at) {
        jdbc.update("INSERT INTO visit_review_response (facility_id, visit_review_id, responding_staff_id, "
                + "responded_as, kind, body, correction_visit_id, created_at) "
                + "SELECT facility_id, id, ?, ?, ?, ?, ?, ?::timestamptz "
                + "FROM visit_review WHERE visit_id = ?", by.userId(), as, kind, body, correction, at, visit);
    }

    /** The answers the patient reads under this visit's report, the same in the list and on its page. */
    private List<String> answersRead(long visit) throws Exception {
        List<String> inList = answersOf(entry(portal.json(read(LIST).andExpect(status().isOk())), visit));
        assertThat(answersOf(portal.json(read(LIST + "/" + visit).andExpect(status().isOk())))).isEqualTo(inList);
        return inList;
    }

    private static List<String> answersOf(JsonNode visit) {
        List<String> answers = new ArrayList<>();
        assertThat(visit.path("review").path("state").asString()).isEqualTo("DISPUTED");
        visit.path("review").path("answers")
                .forEach(a -> answers.add(a.path("kind").asString() + ": " + a.path("body").asString()));
        return answers;
    }

    private static JsonNode entry(JsonNode list, long id) {
        for (JsonNode visit : list) {
            if (visit.path("id").asLong() == id) {
                return visit;
            }
        }
        throw new AssertionError("no visit " + id);
    }

    private ResultActions read(String path) throws Exception {
        return mockMvc.perform(get(path).header("Authorization", "Bearer " + token));
    }

    private static List<Long> ids(JsonNode visits) {
        List<Long> ids = new ArrayList<>();
        visits.forEach(visit -> ids.add(visit.path("id").asLong()));
        return ids;
    }

    /** What the portal account did to this file, oldest first. */
    private List<String> patientRows(long patient) {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? AND actor_type = 'PATIENT' "
                + "ORDER BY id", String.class, patient);
    }
}
