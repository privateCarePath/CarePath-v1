package com.carepath.security.negative;

import static com.carepath.domain.StaffType.DOCTOR;
import static com.carepath.domain.StaffType.RECEPTIONIST;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.AuthorizationCoverageTest;
import com.carepath.security.EndpointScan;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.negative.EndpointRules.Realm;
import com.carepath.security.negative.EndpointRules.Rule;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.RecordingMail;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** REL-5: every endpoint, tried the wrong way and then the right way, with real tokens. */
@AutoConfigureMockMvc
@Import(RecordingMail.Config.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EveryEndpointNegativeIT extends IntegrationTest {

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
    @Autowired
    RecordingMail mail;

    private ClinicWorld.Tools tools;
    /** The clinic whose records are asked for, and the one that asks. Nothing here is allowed to change either. */
    private ClinicWorld theirs;
    private ClinicWorld ours;

    @BeforeAll
    void twoClinics() throws Exception {
        mail.reset();
        PlatformFixtures.clearFacilities(jdbc);
        tools = ClinicWorld.Tools.of(mockMvc, mapper, jdbc, names, hasher, jwt, encoder);
        theirs = new ClinicWorld(tools);
        ours = new ClinicWorld(tools);
    }

    // --- the table -----------------------------------------------------------------------------

    @Test
    void everyEndpointHasARule() {
        Set<String> served = EndpointScan.endpoints().stream().map(EndpointScan.Endpoint::key)
                .collect(Collectors.toCollection(TreeSet::new));
        List<String> ruled = EndpointRules.all().stream().map(Rule::endpoint).sorted().toList();
        assertThat(ruled).as("one row in EndpointRules for each endpoint").containsExactlyElementsOf(served);
    }

    @Test
    void theOpenEndpoints_areTheOnesListedAsPublic() {
        assertThat(rules(Realm.PUBLIC)).extracting(Rule::endpoint)
                .containsExactlyInAnyOrderElementsOf(AuthorizationCoverageTest.PUBLIC_ENDPOINTS);
    }

    // --- the wrong way -------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("closed")
    void nobody_is401(Rule rule) throws Exception {
        refused(401, rule, null, rule.request().apply(theirs));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("closed")
    void anotherRealm_is401(Rule rule) throws Exception {
        for (Map.Entry<Realm, String> other : tokens(theirs).entrySet()) {
            if (other.getKey() != rule.realm()) {
                refused(401, rule, other.getValue(), rule.request().apply(theirs));
            }
        }
    }

    @ParameterizedTest(name = "{0} as {1}")
    @MethodSource("otherRoles")
    void anotherRole_is403(Rule rule, StaffType role) throws Exception {
        refused(403, rule, theirs.token(role), rule.request().apply(theirs));
    }

    @ParameterizedTest(name = "{0} as {1}")
    @MethodSource("namingARecord")
    void anotherClinic_is404(Rule rule, StaffType role) throws Exception {
        refused(404, rule, role == null ? ours.patientToken() : ours.token(role), rule.request().apply(theirs));
    }

    /** The file is the caller's own; the one to link it to is another clinic's. */
    @Test
    void aSecondRecordOfAnotherClinic_is404() throws Exception {
        Rule link = rule("POST /api/v1/patients/{id}/link");
        refused(404, link, ours.token(DOCTOR), Request.to(ours.waitingFile).with(Map.of("main_patient_id", theirs.patient)));
    }

    /** The doctor is the caller's own; the patient who arrives is another clinic's. */
    @Test
    void anArrivalOfAnotherClinicsPatient_is404() throws Exception {
        Rule arrivals = rule("POST /api/v1/appointments/arrivals");
        refused(404, arrivals, ours.token(DOCTOR), Request.plain().with(Map.of("doctor_id", ours.member(DOCTOR).userId(),
                "patient_id", theirs.patient)));
    }

    /** A list names no record, so nothing above refuses it: it must hold the caller's own clinic, and only that. */
    @Test
    void noAnswerHasSomeoneOfAnotherClinic() throws Exception {
        Set<String> withPeople = new TreeSet<>();
        for (Arguments call : rightCallers().toList()) {
            Rule rule = (Rule) call.get()[0];
            if (!rule.endpoint().startsWith("GET ") || rule.realm() == Realm.OPERATOR) {
                continue;
            }
            StaffType role = (StaffType) call.get()[1];
            String answer = send(rule, role == null ? ours.patientToken() : ours.token(role), rule.request().apply(ours))
                    .getContentAsString(StandardCharsets.UTF_8);
            assertThat(answer).as("%s as %s", rule, role).doesNotContain(theirs.mark);
            if (answer.contains(ours.mark)) {
                withPeople.add(rule.endpoint());
            }
        }
        assertThat(withPeople).as("the lists that showed the caller's own people, so that the above proves something")
                .contains("GET /api/v1/appointments", "GET /api/v1/appointments/doctors",
                        "GET /api/v1/patients/{patientId}/allergies", "GET /api/v1/clinic/disputes", "GET /api/v1/clinic/staff",
                        "GET /api/v1/clinic/staff/former", "GET /api/v1/clinic/staff/pending",
                        "GET /api/v1/patients/search", "GET /api/v1/patients/without-id",
                        "GET /api/v1/portal/record-shares");
    }

    /** All of the above again, between two readings of everything the clinic has. */
    @Test
    void noRefusalChangedAnything() throws Exception {
        Map<String, String> theirsBefore = everythingOf(theirs);
        Map<String, String> oursBefore = everythingOf(ours);
        assertThat(theirsBefore.keySet()).contains("visit", "patient", "staff_role", "doctor_licence", "facility",
                "patient_account_link", "visit_review", "allergy_entry", "appointment", "appointment_counter",
                "appointment_event", "record_share", "record_share_request");

        for (Rule rule : closed().toList()) {
            nobody_is401(rule);
            anotherRealm_is401(rule);
        }
        for (Arguments call : otherRoles().toList()) {
            anotherRole_is403((Rule) call.get()[0], (StaffType) call.get()[1]);
        }
        for (Arguments call : namingARecord().toList()) {
            anotherClinic_is404((Rule) call.get()[0], (StaffType) call.get()[1]);
        }
        aSecondRecordOfAnotherClinic_is404();

        assertThat(everythingOf(theirs)).isEqualTo(theirsBefore);
        assertThat(everythingOf(ours)).isEqualTo(oursBefore);
    }

    // --- the right way: without it, the refusals above would prove nothing -----------------------

    @ParameterizedTest(name = "{0} as {1}")
    @MethodSource("rightCallers")
    void theRightCaller_getsIn(Rule rule, StaffType role) throws Exception {
        ClinicWorld world = new ClinicWorld(tools);
        Request request = rule.request().apply(world);
        String token = switch (rule.realm()) {
            case STAFF -> request.by() == null ? world.token(role) : world.token(request.by());
            case PATIENT -> world.patientToken();
            case OPERATOR -> world.operatorToken();
            case PUBLIC -> throw new IllegalArgumentException(rule.endpoint());
        };
        MockHttpServletResponse answer = send(rule, token, request);
        assertThat(answer.getStatus()).as("%s: %s", rule, answer.getContentAsString()).isBetween(200, 299);
    }

    // ------------------------------------------------------------------------------------------

    static Stream<Rule> closed() {
        return EndpointRules.all().stream().filter(rule -> rule.realm() != Realm.PUBLIC);
    }

    static Stream<Arguments> otherRoles() {
        return rules(Realm.STAFF).stream().flatMap(rule -> Stream.of(StaffType.values())
                .filter(role -> !rule.roles().contains(role)).map(role -> Arguments.of(rule, role)));
    }

    static Stream<Arguments> namingARecord() {
        return rightCallers().filter(call -> ((Rule) call.get()[0]).namesARecord());
    }

    static Stream<Arguments> rightCallers() {
        return closed().flatMap(rule -> rule.realm() == Realm.STAFF
                ? rule.roles().stream().map(role -> Arguments.of(rule, role)) : Stream.of(Arguments.of(rule, null)));
    }

    private static List<Rule> rules(Realm realm) {
        return EndpointRules.all().stream().filter(rule -> rule.realm() == realm).toList();
    }

    private static Rule rule(String endpoint) {
        return EndpointRules.all().stream().filter(rule -> rule.endpoint().equals(endpoint)).findFirst().orElseThrow();
    }

    private static Map<Realm, String> tokens(ClinicWorld world) {
        return Map.of(Realm.STAFF, world.token(RECEPTIONIST), Realm.PATIENT, world.patientToken(),
                Realm.OPERATOR, world.operatorToken());
    }

    private void refused(int status, Rule rule, String token, Request request) throws Exception {
        MockHttpServletResponse answer = send(rule, token, request);
        assertThat(answer.getStatus()).as("%s: %s", rule, answer.getContentAsString()).isEqualTo(status);
    }

    private MockHttpServletResponse send(Rule rule, String token, Request request) throws Exception {
        String[] endpoint = rule.endpoint().split(" ");
        MockHttpServletRequestBuilder call = MockMvcRequestBuilders.request(HttpMethod.valueOf(endpoint[0]), endpoint[1],
                request.ids().toArray());
        request.query().forEach((name, value) -> call.param(name, value.toString()));
        if (request.body() != null) {
            call.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request.body()));
        }
        if (token != null) {
            call.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(call).andReturn().getResponse();
    }

    /**
     * Every row that belongs to the clinic, by table: each table with a clinic's id in it, the clinic itself, and
     * its patient's account. Only the access log is left out: it may grow.
     */
    private Map<String, String> everythingOf(ClinicWorld world) {
        Map<String, String> rows = new TreeMap<>();
        for (Map<String, Object> column : jdbc.queryForList("""
                SELECT c.table_name, min(c.column_name) AS clinic FROM information_schema.columns c
                JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name
                WHERE c.table_schema = 'public' AND c.column_name IN ('facility_id', 'clinic_id')
                  AND t.table_type = 'BASE TABLE' AND c.table_name <> 'access_log' GROUP BY c.table_name""")) {
            String table = column.get("table_name").toString();
            rows.put(table, rows(table, column.get("clinic") + " = " + world.clinic));
        }
        rows.put("facility", rows("facility", "id = " + world.clinic));
        rows.put("patient_account", rows("patient_account", "id = " + world.account));
        return rows;
    }

    private String rows(String table, String where) {
        return new ArrayList<>(jdbc.queryForList("SELECT t::text FROM " + table + " t WHERE " + where + " ORDER BY 1",
                String.class)).toString();
    }
}
