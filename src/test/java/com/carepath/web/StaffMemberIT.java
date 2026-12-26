package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** STP-1 to 4: the page of one staff member. */
@AutoConfigureMockMvc
class StaffMemberIT extends IntegrationTest {

    private static final String PERSON = "/api/v1/clinic/staff/people/{id}";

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

    private StaffFixtures staff;
    private VisitFixtures visits;
    private long clinic;
    private Member admin;
    private Member doctor;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        doctor = staff.active(clinic, StaffType.DOCTOR);
    }

    @Test
    void anAdministratorSeesThePerson() throws Exception {
        staff.grant(doctor, StaffType.RECEPTIONIST, "ACTIVE");
        staff.grant(doctor, StaffType.ADMIN, "ACTIVE");
        staff.grant(doctor, StaffType.NURSE, "REJECTED");

        JsonNode page = json(person(admin.auth(), doctor.personId()).andExpect(status().isOk()));

        assertThat(page.get("person_id").asLong()).isEqualTo(doctor.personId());
        assertThat(page.get("full_name").asText()).isEqualTo("Staff Person");
        assertThat(page.get("email").asText()).isEqualTo(staff.email(doctor));
        assertThat(types(page)).containsExactly("ADMIN", "DOCTOR", "RECEPTIONIST");
        assertThat(page.at("/roles/1/specialty").asText()).isEqualTo("General Practice");
        assertThat(OffsetDateTime.parse(page.at("/roles/1/joined_at").asText()))
                .isAfter(OffsetDateTime.now().minusMinutes(5));
        List<String> fields = new ArrayList<>();
        page.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).as("no national ID, password or login id")
                .containsExactlyInAnyOrder("person_id", "full_name", "email", "self", "roles", "visits_recorded",
                        "licence_status");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "VERIFIED", "REJECTED", "WITHDRAWN"})
    void theAdministrator_seesTheStateButNeverTheNumberOrReason(String state) throws Exception {
        Member unchecked = staff.uncheckedDoctor(clinic);
        assertThat(json(person(admin.auth(), unchecked.personId())).get("licence_status").asText()).isEqualTo("NOT_SENT");

        staff.licence(unchecked, state, "204417");
        String page = person(admin.auth(), unchecked.personId()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("\"licence_status\":\"" + state + "\"").doesNotContain("204417", "card is not theirs");
    }

    @Test
    void someoneWhoIsNoDoctor_hasNoLicenceLine() throws Exception {
        assertThat(json(person(admin.auth(), admin.personId())).has("licence_status")).isFalse();
    }

    @Test
    void visits_countOnlyWhatTheyRecorded() throws Exception {
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        Member colleague = staff.active(clinic, StaffType.DOCTOR);
        long patient = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                .register(desk.auth(), PatientFixtures.nationalId(1972), "Mona Ali", "01001234567");
        long first = visit(patient, "2026-04-02T10:00:00Z");
        long second = visit(patient, "2026-03-01T10:00:00Z");
        visits.record(colleague.auth(), patient, "Fever");
        amend(colleague, first);
        amend(doctor, second);
        long withdrawn = visits.record(doctor.auth(), patient, "Wrong file");
        long itsCorrection = amend(doctor, withdrawn);
        for (long version : new long[] {itsCorrection, withdrawn}) {
            visits.post(admin.auth(), "/api/v1/visits/" + version + "/void", Map.of("reason", "wrong file"))
                    .andExpect(status().is2xxSuccessful());
        }

        JsonNode page = json(person(admin.auth(), doctor.personId()));

        assertThat(page.get("visits_recorded").asLong()).isEqualTo(2);
        assertThat(OffsetDateTime.parse(page.get("last_visit_at").asText()).toInstant())
                .isEqualTo("2026-04-02T10:00:00Z");
        assertThat(json(person(admin.auth(), admin.personId())).get("visits_recorded").asLong()).isZero();
    }

    @Test
    void self_isTrueOnlyOnYourOwnPage() throws Exception {
        person(admin.auth(), admin.personId()).andExpect(jsonPath("$.self").value(true));
        person(admin.auth(), doctor.personId()).andExpect(jsonPath("$.self").value(false));
    }

    /** Review Focus 2: the page goes by the roles held now. */
    @Test
    void noActiveRole_is404() throws Exception {
        Member removed = staff.member(clinic, StaffType.NURSE, "REJECTED", true);
        Member invited = staff.pending(clinic, StaffType.NURSE);
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        JsonNode unknown = refused(person(admin.auth(), 999_999_999L));
        assertThat(unknown.get("code").asText()).isEqualTo("STAFF_ROLE_NOT_FOUND");
        for (Member member : List.of(removed, invited, elsewhere)) {
            assertThat(refused(person(admin.auth(), member.personId()))).isEqualTo(unknown);
        }

        staff.grant(doctor, StaffType.NURSE, "ACTIVE");
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'moved' WHERE id = ?", doctor.grantId());
        assertThat(types(json(person(admin.auth(), doctor.personId()).andExpect(status().isOk())))).containsExactly("NURSE");
    }

    @Test
    void rolesInAnotherClinic_areNotShown() throws Exception {
        long elsewhere = staff.verifiedClinic();
        staff.alsoIn(elsewhere, doctor, StaffType.ADMIN);
        assertThat(types(json(person(admin.auth(), doctor.personId())))).containsExactly("DOCTOR");
    }

    @Test
    void onlyAnAdministrator() throws Exception {
        for (StaffType type : List.of(StaffType.DOCTOR, StaffType.NURSE, StaffType.RECEPTIONIST)) {
            person(staff.active(clinic, type).auth(), doctor.personId()).andExpect(status().isForbidden());
        }
        person(TestAuthentication.platformAdmin(1), doctor.personId()).andExpect(status().isForbidden());
        mockMvc.perform(get(PERSON, doctor.personId())).andExpect(status().isUnauthorized());

        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", clinic);
        person(admin.auth(), doctor.personId()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }

    private long visit(long patient, String at) throws Exception {
        return mapper.readTree(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits",
                        Map.of("diagnosis", "Flu", "visit_datetime", at)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private long amend(Member by, long visit) throws Exception {
        String body = visits.post(by.auth(), "/api/v1/visits/" + visit + "/amend",
                        Map.of("diagnosis", "Corrected", "amendment_reason", "typo"))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asLong();
    }

    private ResultActions person(RequestPostProcessor auth, long id) throws Exception {
        return mockMvc.perform(get(PERSON, id).with(auth));
    }

    private static List<String> types(JsonNode page) {
        List<String> types = new ArrayList<>();
        page.get("roles").forEach(role -> types.add(role.get("staff_type").asText()));
        return types;
    }

    private JsonNode refused(ResultActions actions) throws Exception {
        ObjectNode body = (ObjectNode) json(actions.andExpect(status().isNotFound()));
        body.remove(List.of("timestamp", "path"));
        return body;
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
