package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** LIC-1 to 5 and 12: what only a doctor may change needs a verified licence. Reading doesn't. */
@AutoConfigureMockMvc
class DoctorGateIT extends IntegrationTest {

    private static final String PASSWORD = "a-long-test-password-1";

    /** Everything a doctor may do that writes. */
    enum Gated { RECORD, CORRECT, ANSWER_REPORT, GIVE_LINK, LINK_FILE, UNLINK_FILE, CORRECT_ALLERGY, REMOVE_ALLERGY }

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
    PasswordEncoder encoder;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private VisitFixtures visits;
    private long clinic;
    private Member checked;
    private Member doctor;
    private Member desk;
    private Member admin;
    private long patient;
    private long emergency;
    private long linkedFile;
    private long visit;
    private long allergy;
    private String patientToken;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        checked = staff.active(clinic, StaffType.DOCTOR);
        doctor = staff.uncheckedDoctor(clinic);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        admin = staff.active(clinic, StaffType.ADMIN);

        String card = PatientFixtures.nationalId(1973);
        patient = patients.register(desk.auth(), card, "Mona Ali", "01001234567");
        emergency = patients.openWithoutId(checked.auth(), Map.of());
        linkedFile = patients.openWithoutId(checked.auth(), Map.of());
        visits.post(checked.auth(), "/api/v1/patients/" + linkedFile + "/link", Map.of("main_patient_id", patient))
                .andExpect(status().isOk());
        visit = visits.record(checked.auth(), patient, "Flu");
        allergy = new AllergyFixtures(mockMvc, mapper, jdbc).added(checked.auth(), patient, "Dust");
        portal.checkCard(desk, patient, card).andExpect(status().isOk());
        patientToken = jwt.issuePatient(portal.activeAccount(checked, patient, PortalFixtures.email(), "hash"), 0);
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/dispute").header("Authorization", "Bearer " + patientToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"I_DID_NOT_ATTEND\"}"))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @EnumSource(Gated.class)
    void anUncheckedDoctor_changesNothing(Gated action) throws Exception {
        Map<String, Long> before = rows();
        refused(perform(action, doctor.auth()));
        for (String state : List.of("PENDING", "REJECTED", "WITHDRAWN")) {
            jdbc.update("DELETE FROM doctor_licence WHERE app_user_id = ?", doctor.userId());
            staff.licence(doctor, state, "204417");
            refused(perform(action, doctor.auth()));
        }
        assertThat(rows()).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Gated.class)
    void onceVerified_theyCan(Gated action) throws Exception {
        staff.licence(doctor, "VERIFIED", "204417");
        perform(action, doctor.auth()).andExpect(status().is2xxSuccessful());
    }

    @Test
    void readingStaysOpen() throws Exception {
        for (String path : List.of("/api/v1/patients/" + patient, "/api/v1/patients/" + patient + "/visits",
                "/api/v1/patients/search?q=mona&phone=01001234567", "/api/v1/patients/" + patient + "/portal-access")) {
            visits.get(doctor.auth(), path).andExpect(status().isOk());
        }
        patients.openWithoutId(doctor.auth(), Map.of("description", "about 40"));
    }

    /** The same access token before, between and after: the state never comes from it. */
    @Test
    void theOperatorsDecision_worksOnTheNextRequestOfTheSameSession() throws Exception {
        staff.password(doctor, PASSWORD, encoder);
        String token = json(mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", staff.email(doctor), "password", PASSWORD,
                        "facility_id", clinic))))).get("token").asString();
        RequestPostProcessor session = request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
        long licence = staff.licence(doctor, "PENDING", "204417");
        refused(perform(Gated.RECORD, session));

        jdbc.update("UPDATE doctor_licence SET state = 'VERIFIED', decided_at = now() WHERE id = ?", licence);
        perform(Gated.RECORD, session).andExpect(status().isCreated());

        jdbc.update("UPDATE doctor_licence SET state = 'WITHDRAWN', reason = 'x' WHERE id = ?", licence);
        refused(perform(Gated.RECORD, session));
    }

    @Test
    void visitsRecordedBefore_stayAfterAWithdrawal() throws Exception {
        jdbc.update("UPDATE doctor_licence SET state = 'WITHDRAWN', reason = 'x' WHERE app_user_id = ?", checked.userId());
        assertThat(json(visits.get(checked.auth(), "/api/v1/patients/" + patient + "/visits"))).hasSize(1);
        assertThat(mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", "Bearer " + patientToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).contains("Flu");
        refused(perform(Gated.CORRECT, checked.auth()));
    }

    /** LIC-3. */
    @Test
    void someoneWhoIsBoth_answersAsAnAdministrator_untilTheirLicenceIsVerified() throws Exception {
        staff.grant(doctor, StaffType.ADMIN, "ACTIVE");
        RequestPostProcessor both = TestAuthentication.staff(doctor.userId(), doctor.personId(), clinic,
                StaffType.ADMIN, StaffType.DOCTOR);
        perform(Gated.ANSWER_REPORT, both).andExpect(status().isCreated());
        staff.licence(doctor, "VERIFIED", "204417");
        perform(Gated.ANSWER_REPORT, both).andExpect(status().isCreated());

        assertThat(jdbc.queryForList("SELECT responded_as FROM visit_review_response WHERE facility_id = ? ORDER BY id",
                String.class, clinic)).containsExactly("ADMIN", "DOCTOR");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRevokedDoctor_isStillToldThat(boolean verified) throws Exception {
        if (verified) {
            staff.licence(doctor, "VERIFIED", "204417");
        }
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());
        for (Gated action : Gated.values()) {
            perform(action, doctor.auth()).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        }
    }

    /** LIC-5: each login is checked by itself. */
    @Test
    void aDoctorAtTwoClinics_isCheckedAtEach() throws Exception {
        long second = staff.verifiedClinic();
        Member there = staff.alsoIn(second, checked, StaffType.DOCTOR);
        jdbc.update("DELETE FROM doctor_licence WHERE app_user_id = ?", there.userId());
        long patientThere = patients.register(staff.active(second, StaffType.RECEPTIONIST).auth(),
                PatientFixtures.nationalId(1975), "Omar Said", "01009998888");

        refused(visits.post(there.auth(), "/api/v1/patients/" + patientThere + "/visits", Map.of("diagnosis", "Flu")));
        perform(Gated.RECORD, checked.auth()).andExpect(status().isCreated());
    }

    /** LIC-5: a doctor who left and is invited again keeps the login, and the check with it. */
    @Test
    void aDoctorInvitedAgain_isStillVerified() throws Exception {
        leavesAndReturns(checked, "General practice ");
        perform(Gated.RECORD, checked.auth()).andExpect(status().isCreated());
        assertThat(states(checked)).containsExactly("VERIFIED");
    }

    /**
     * LIC-5: the operator ticked that the specialty fits, and visits show it. A clinic that types another one
     * sends the number for checking again, as a new request: a page open on the old one can't verify it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"VERIFIED", "PENDING"})
    void aDoctorInvitedAgainWithAnotherSpecialty_isCheckedAgain(String state) throws Exception {
        long before = staff.licence(doctor, state, "204417");

        leavesAndReturns(doctor, "Neurology");

        refused(perform(Gated.RECORD, doctor.auth()));
        assertThat(states(doctor)).containsExactly("REPLACED", "PENDING");
        assertThat(jdbc.queryForMap("SELECT syndicate, number, clinic_id FROM doctor_licence WHERE app_user_id = ? "
                + "AND id > ?", doctor.userId(), before))
                .isEqualTo(Map.of("syndicate", "DOCTORS", "number", "204417", "clinic_id", clinic));
    }

    /** Nothing waits and nothing is verified, so there is nothing to check again. */
    @Test
    void aRejectedDoctorInvitedAgainWithAnotherSpecialty_staysRejected() throws Exception {
        staff.licence(doctor, "REJECTED", "204417");
        leavesAndReturns(doctor, "Neurology");
        assertThat(states(doctor)).containsExactly("REJECTED");
    }

    /** A year at the desk in between doesn't hide that the specialty changed. */
    @Test
    void theSpecialtyIsComparedWithTheLastOneAsADoctor() throws Exception {
        leavesAndReturns(checked, null);
        assertThat(states(checked)).containsExactly("VERIFIED");
        leavesAndReturns(checked, "Neurology");
        assertThat(states(checked)).containsExactly("REPLACED", "PENDING");
    }

    /** Removed, invited again and joined: as a doctor in this specialty, or at the desk without one. */
    private void leavesAndReturns(Member member, String specialty) throws Exception {
        String person = "/api/v1/clinic/staff/people/" + member.personId();
        visits.post(admin.auth(), person + "/remove", Map.of("reason", "left")).andExpect(status().isNoContent());
        perform(Gated.RECORD, member.auth()).andExpect(status().isForbidden());
        JsonNode invite = json(visits.post(admin.auth(), person + "/invite", specialty == null
                ? Map.of("staff_types", List.of("RECEPTIONIST"))
                : Map.of("staff_types", List.of("DOCTOR"), "specialty", specialty)).andExpect(status().isCreated()));
        mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", InviteIT.token(invite), "password", PASSWORD))))
                .andExpect(status().isOk());
    }

    private List<String> states(Member member) {
        return jdbc.queryForList("SELECT state FROM doctor_licence WHERE app_user_id = ? ORDER BY id", String.class,
                member.userId());
    }

    private ResultActions perform(Gated action, RequestPostProcessor as) throws Exception {
        return switch (action) {
            case RECORD -> visits.post(as, "/api/v1/patients/" + patient + "/visits", Map.of("diagnosis", "Cold"));
            case CORRECT -> visits.post(as, "/api/v1/visits/" + visit + "/amend",
                    Map.of("diagnosis", "Cold", "amendment_reason", "typo"));
            case ANSWER_REPORT -> visits.post(as, "/api/v1/visits/" + visit + "/dispute/responses",
                    Map.of("body", "We are checking"));
            case GIVE_LINK -> visits.post(as, "/api/v1/patients/" + patient + "/portal-access/setup-link", Map.of());
            case LINK_FILE -> visits.post(as, "/api/v1/patients/" + emergency + "/link",
                    Map.of("main_patient_id", patient));
            case UNLINK_FILE -> visits.post(as, "/api/v1/patients/" + linkedFile + "/unlink", Map.of());
            case CORRECT_ALLERGY -> visits.post(as, "/api/v1/allergies/" + allergy + "/correct",
                    Map.of("substance", "Pollen", "reason", "typo"));
            case REMOVE_ALLERGY -> visits.post(as, "/api/v1/allergies/" + allergy + "/remove", Map.of("reason", "typo"));
        };
    }

    private static void refused(ResultActions result) throws Exception {
        result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DOCTOR_NOT_VERIFIED"));
    }

    private Map<String, Long> rows() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of("visit", "visit_review_response", "patient_setup_token", "allergy_entry",
                "allergy_entry_end", "access_log")) {
            counts.put(table, jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class));
        }
        counts.put("links", jdbc.queryForObject("SELECT count(*) FROM patient WHERE main_patient_id IS NOT NULL", Long.class));
        return counts;
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
