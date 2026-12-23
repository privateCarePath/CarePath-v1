package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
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
        assertThat(first.path("clinic").asText()).isEqualTo("Alexandria Clinic");
        assertThat(first.path("doctor_name").asText()).isEqualTo("Dr Salma");
        assertThat(first.path("doctor_specialty").asText()).isEqualTo("Dermatology");
        assertThat(first.path("diagnosis").asText()).isEqualTo("Eczema");
        assertThat(first.path("visit_datetime").asText()).isEqualTo("2026-11-20T09:00:00Z");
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
        assertThat(nested.get(0).path("reason").asText()).isEqualTo("X-ray came back");
        assertThat(nested.get(0).path("diagnosis").asText()).isEqualTo("Bronchitis");
        assertThat(nested.get(0).path("doctor_name").asText()).isEqualTo("Dr Hany");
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
        assertThat(list.get(0).path("correction_reason").asText()).isEqualTo("X-ray came back");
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
        visits.post(staff.active(doctorA.facilityId(), StaffType.ADMIN).auth(), "/api/v1/visits/" + visit + "/void",
                Map.of("reason", "Wrong file")).andExpect(status().is2xxSuccessful());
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
