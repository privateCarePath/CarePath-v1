package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A signed-in patient confirms or reports one of their visits (REV-4). */
@AutoConfigureMockMvc
class PortalReviewIT extends IntegrationTest {

    private static final String VISITS = "/api/v1/portal/visits/";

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
    private Member doctor;
    private long patient;
    private long account;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        patient = register(doctor, PatientFixtures.nationalId(1980));
        account = portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash");
        token = jwt.issuePatient(account, 0);
    }

    @Test
    void confirm_writesOneReview_andOnePatientRow() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        JsonNode review = portal.json(confirm(visit).andExpect(status().isCreated()));

        assertThat(review.path("state").asText()).isEqualTo("CONFIRMED");
        assertThat(review.has("reason")).isFalse();
        assertThat(review.has("detail")).isFalse();
        assertThat(review.path("reviewed_at").asText()).endsWith("Z");
        assertThat(review.path("answers").isArray()).isTrue();
        assertThat(review.path("answers")).isEmpty();
        assertThat(reviews(visit)).isOne();
        assertThat(jdbc.queryForMap("SELECT facility_id, state, dispute_reason, dispute_detail, created_by_account_id "
                + "FROM visit_review WHERE visit_id = ?", visit))
                .containsEntry("facility_id", doctor.facilityId()).containsEntry("state", "CONFIRMED")
                .containsEntry("dispute_reason", null).containsEntry("dispute_detail", null)
                .containsEntry("created_by_account_id", account);
        assertThat(patientRows()).containsExactly("PATIENT_REVIEW_CONFIRMED");
        assertThat(jdbc.queryForMap("SELECT facility_id, person_id, patient_account_id, user_id FROM access_log "
                + "WHERE patient_id = ? AND action = 'PATIENT_REVIEW_CONFIRMED'", patient))
                .containsEntry("facility_id", doctor.facilityId()).containsEntry("person_id", portal.personOf(patient))
                .containsEntry("patient_account_id", account).containsEntry("user_id", null);
    }

    @Test
    void dispute_keepsTheReasonAndTheWords_andTheVisitRowIsUnchanged() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        String before = row(visit);

        dispute(visit, "NOT_THIS_DOCTOR", " \n I saw someone else \t").andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("DISPUTED"))
                .andExpect(jsonPath("$.reason").value("NOT_THIS_DOCTOR"))
                .andExpect(jsonPath("$.detail").value("I saw someone else"))
                .andExpect(jsonPath("$.answers").isEmpty());

        assertThat(jdbc.queryForMap("SELECT state, dispute_reason, dispute_detail FROM visit_review "
                + "WHERE visit_id = ?", visit)).containsEntry("state", "DISPUTED")
                .containsEntry("dispute_reason", "NOT_THIS_DOCTOR")
                .containsEntry("dispute_detail", "I saw someone else");
        assertThat(row(visit)).isEqualTo(before);
        assertThat(patientRows()).containsExactly("PATIENT_REVIEW_DISPUTED");
    }

    @Test
    void blankWords_countAsNone() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        dispute(visit, "I_DID_NOT_ATTEND", " \n\t ").andExpect(status().isCreated())
                .andExpect(jsonPath("$.detail").doesNotExist());

        assertThat(jdbc.queryForObject("SELECT dispute_detail FROM visit_review WHERE visit_id = ?", String.class,
                visit)).isNull();
    }

    @Test
    void otherWithoutWords_is400() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        for (String words : new String[] {null, "", "   ", "\n\t\r\n"}) {
            dispute(visit, "OTHER", words).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("DISPUTE_DETAIL_REQUIRED"));
        }
        assertNothingWritten(visit);
    }

    @Test
    void wordsOver1000_are400() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        dispute(visit, "OTHER", "a".repeat(1001)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertNothingWritten(visit);
        dispute(visit, "OTHER", "a".repeat(1000)).andExpect(status().isCreated());
    }

    @Test
    void anUnknownReason_is400() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        dispute(visit, "BORED", "words").andExpect(status().isBadRequest());
        dispute(visit, null, "words").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertNothingWritten(visit);
    }

    @Test
    void aStaffToken_isRefused() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");

        mockMvc.perform(post(VISITS + visit + "/confirm").with(doctor.auth())).andExpect(status().isForbidden());
        mockMvc.perform(post(VISITS + visit + "/dispute").with(doctor.auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"NOT_THIS_DOCTOR\"}")).andExpect(status().isForbidden());
        assertNothingWritten(visit);
    }

    @Test
    void aSecondReview_is409_andWritesNothing() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        confirm(visit).andExpect(status().isCreated());

        confirm(visit).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_ALREADY_REVIEWED"));
        dispute(visit, "I_DID_NOT_ATTEND", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_ALREADY_REVIEWED"));

        assertThat(reviews(visit)).isOne();
        assertThat(patientRows()).containsExactly("PATIENT_REVIEW_CONFIRMED");
    }

    @Test
    void twoAtOnce_oneWins() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return confirm(visit).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> call : calls) {
                statuses.add(call.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(reviews(visit)).isOne();
        assertThat(patientRows()).containsExactly("PATIENT_REVIEW_CONFIRMED");
    }

    @Test
    void aCorrectedVisit_canOnlyBeReviewedAtItsNewestVersion() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        long first = amend(visit, "Bronchitis");
        confirm(visit).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VISIT_CHANGED"));
        long second = amend(visit, "Pneumonia");
        confirm(first).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VISIT_CHANGED"));
        assertThat(patientRows()).isEmpty();

        confirm(second).andExpect(status().isCreated());
        assertThat(reviews(visit) + reviews(first)).isZero();
        assertThat(reviews(second)).isOne();
    }

    @Test
    void aVisitReviewedBeforeItWasCorrected_answersVisitChanged_andTheCorrectionCanBeReviewed() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        confirm(visit).andExpect(status().isCreated());
        long correction = amend(visit, "Bronchitis");

        confirm(visit).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VISIT_CHANGED"));
        dispute(correction, "ATTENDED_BUT_CONTENT_WRONG", null).andExpect(status().isCreated());
        assertThat(reviews(correction)).isOne();
    }

    @Test
    void aVisitThePatientCannotSee_is404_withNothingWritten() throws Exception {
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        long unlinked = visits.record(elsewhere.auth(), register(elsewhere, PatientFixtures.nationalId(1980)), "Eczema");
        long stranger = visits.record(doctor.auth(), register(doctor, PatientFixtures.nationalId(1981)), "Not mine");
        long hidden = record(Map.of("diagnosis", "Kept from the patient", "patient_visible", false));
        long voided = visits.record(doctor.auth(), patient, "Wrong file");
        voidVisit(voided);
        long reviewedThenVoided = visits.record(doctor.auth(), patient, "Flu");
        confirm(reviewedThenVoided).andExpect(status().isCreated());
        voidVisit(reviewedThenVoided);

        String unknown = notFound(999_999_999L);
        for (long id : new long[] {unlinked, stranger, hidden, voided, reviewedThenVoided}) {
            assertThat(notFound(id)).isEqualTo(unknown);
        }
        for (long id : new long[] {unlinked, stranger, hidden, voided}) {
            assertThat(reviews(id)).isZero();
        }

        long reviewedThenRemoved = visits.record(doctor.auth(), patient, "Cough");
        confirm(reviewedThenRemoved).andExpect(status().isCreated());
        long removed = visits.record(doctor.auth(), patient, "Cold");
        portal.remove(staff.active(doctor.facilityId(), StaffType.ADMIN), patient, "Asked to leave")
                .andExpect(status().isOk());
        assertThat(notFound(removed)).isEqualTo(unknown);
        assertThat(notFound(reviewedThenRemoved)).isEqualTo(unknown);
        assertThat(reviews(removed)).isZero();
        assertThat(patientRows()).containsExactly("PATIENT_REVIEW_CONFIRMED", "PATIENT_REVIEW_CONFIRMED");
    }

    /** The patient still reads it, as withdrawn, but there is nothing left to review. */
    @Test
    void aReportedAndVoidedVisit_is404_atItsOwnId() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        dispute(visit, "I_DID_NOT_ATTEND", null).andExpect(status().isCreated());
        voidVisit(visit);
        mockMvc.perform(get(VISITS + visit).header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        assertThat(notFound(visit)).isEqualTo(notFound(999_999_999L));
        assertThat(reviews(visit)).isOne();
    }

    @Test
    void aReview_spendsTheReadAllowance() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        for (int i = 0; i < 30; i++) {
            mockMvc.perform(get(VISITS + visit).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }

        confirm(visit).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PORTAL_VISITS_RATE_LIMITED"));
        dispute(visit, "NOT_THIS_DOCTOR", null).andExpect(status().isTooManyRequests());
        assertThat(reviews(visit)).isZero();
        assertThat(patientRows()).hasSize(30).containsOnly("PORTAL_VIEW_VISIT");
    }

    /** A transaction holds a database connection, and a hung Redis would keep it from the staff's requests. */
    @Test
    void theAllowance_isSpentBeforeATransactionStarts() throws Exception {
        long visit = visits.record(doctor.auth(), patient, "Flu");
        PortalVisitService service = AopTestUtils.getUltimateTargetObject(portalVisits);
        Object real = ReflectionTestUtils.getField(service, "readLimiter");
        List<Boolean> inTransaction = new ArrayList<>();
        ReflectionTestUtils.setField(service, "readLimiter", (RateLimiter) key ->
                inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive()));
        try {
            confirm(visit).andExpect(status().isCreated());
        } finally {
            ReflectionTestUtils.setField(service, "readLimiter", real);
        }

        assertThat(inTransaction).containsExactly(false);
    }

    // ------------------------------------------------------------------

    private long register(Member at, String card) throws Exception {
        return patients.register(staff.active(at.facilityId(), StaffType.RECEPTIONIST).auth(), card, "Mona Ali",
                "01001234567");
    }

    private long record(Map<String, Object> body) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits", body)
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
    }

    private long amend(long visit, String diagnosis) throws Exception {
        Map<String, Object> body = Map.of("diagnosis", diagnosis, "amendment_reason", "X-ray came back");
        return portal.json(visits.post(doctor.auth(), "/api/v1/visits/" + visit + "/amend", body)
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
    }

    private void voidVisit(long visit) throws Exception {
        visits.post(staff.active(doctor.facilityId(), StaffType.ADMIN).auth(), "/api/v1/visits/" + visit + "/void",
                Map.of("reason", "Wrong file")).andExpect(status().is2xxSuccessful());
    }

    private ResultActions confirm(long visit) throws Exception {
        return mockMvc.perform(post(VISITS + visit + "/confirm").header("Authorization", "Bearer " + token));
    }

    private ResultActions dispute(long visit, String reason, String detail) throws Exception {
        var body = mapper.createObjectNode().put("reason", reason).put("detail", detail);
        return mockMvc.perform(post(VISITS + visit + "/dispute").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    /** The 404's code and message, which must not differ between the ways of not seeing a visit. */
    private String notFound(long visit) throws Exception {
        JsonNode body = portal.json(confirm(visit).andExpect(status().isNotFound()));
        JsonNode disputed = portal.json(dispute(visit, "NOT_THIS_DOCTOR", null).andExpect(status().isNotFound()));
        assertThat(body.path("code").asText()).isEqualTo("VISIT_NOT_FOUND");
        assertThat(disputed.path("code")).isEqualTo(body.path("code"));
        assertThat(disputed.path("message")).isEqualTo(body.path("message"));
        return body.path("code").asText() + " " + body.path("message").asText();
    }

    private void assertNothingWritten(long visit) {
        assertThat(reviews(visit)).isZero();
        assertThat(patientRows()).isEmpty();
    }

    private int reviews(long visit) {
        return jdbc.queryForObject("SELECT count(*) FROM visit_review WHERE visit_id = ?", Integer.class, visit);
    }

    private String row(long visit) {
        return jdbc.queryForObject("SELECT row_to_json(v)::text FROM visit v WHERE id = ?", String.class, visit);
    }

    /** What the portal account did to this file, oldest first. */
    private List<String> patientRows() {
        return jdbc.queryForList("SELECT action FROM access_log WHERE patient_id = ? AND actor_type = 'PATIENT' "
                + "ORDER BY id", String.class, patient);
    }
}
