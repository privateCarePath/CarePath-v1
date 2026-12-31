package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.Tokens;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.ShareFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** The doctor asks for the patient's record from other clinics (SHR-1, SHR-3, SHR-4). */
@AutoConfigureMockMvc
class RecordShareRequestIT extends IntegrationTest {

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
    private ShareFixtures shares;
    private long clinic;
    private Member doctor;
    private long file;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        shares = new ShareFixtures(mockMvc, mapper, jdbc, jwt);
        clinic = staff.verifiedClinic();
        doctor = staff.active(clinic, StaffType.DOCTOR);
        file = patients.register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
    }

    @Test
    void theAnswerIsALinkForFiveMinutes_andOnlyItsHashIsKept() throws Exception {
        int logged = logged();
        var answer = shares.ask(doctor, file);
        JsonNode json = shares.json(answer, 201);
        assertThat(answer.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
        String link = json.path("share_link").asString();
        assertThat(link).startsWith("https://app.carepath.test/portal/share#token=");
        assertThat(OffsetDateTime.parse(json.path("expires_at").asString()))
                .isCloseTo(OffsetDateTime.now().plusMinutes(5), within(20, ChronoUnit.SECONDS));

        String token = link.substring(link.indexOf('=') + 1);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM record_share_request WHERE patient_id = ?", file);
        assertThat(row).containsEntry("token_hash", Tokens.sha256Hex(token)).containsEntry("app_user_id", doctor.userId())
                .containsEntry("staff_role_id", doctor.grantId()).containsEntry("facility_id", clinic);
        assertThat(row.toString()).doesNotContain(token);
        assertThat(row.get("doctor_licence_id")).isEqualTo(jdbc.queryForObject(
                "SELECT id FROM doctor_licence WHERE app_user_id = ?", Long.class, doctor.userId()));
        assertThat(logged()).as("asking opens nothing").isEqualTo(logged);
    }

    @ParameterizedTest
    @EnumSource(value = StaffType.class, names = "DOCTOR", mode = EnumSource.Mode.EXCLUDE)
    void onlyADoctorAsks(StaffType type) throws Exception {
        Member other = staff.active(clinic, type);
        assertThat(shares.refused(shares.ask(other, file), 403)).isEqualTo("FORBIDDEN");
        assertThat(shares.refused(shares.state(other, file), 403)).isEqualTo("FORBIDDEN");
        assertThat(requests()).isZero();
    }

    @Test
    void theRoleMustBeActive_andTheLicenceVerified() throws Exception {
        assertThat(shares.refused(shares.ask(staff.uncheckedDoctor(clinic), file), 403)).isEqualTo("DOCTOR_NOT_VERIFIED");
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());
        staff.grant(doctor, StaffType.NURSE, "ACTIVE");
        assertThat(shares.refused(shares.ask(doctor, file), 403)).isEqualTo("DOCTOR_GRANT_REQUIRED");
        assertThat(requests()).isZero();
    }

    /** A portal account has a national ID, so no other file could ever be shared to. */
    @Test
    void onlyFromAFileWithANationalId() throws Exception {
        long passport = patients.registerByPassport(doctor.auth(), "A1234567" + clinic, "John Smith", "01001234567");
        assertThat(shares.refused(shares.ask(doctor, passport), 409)).isEqualTo("PORTAL_NEEDS_NATIONAL_ID");
        long unknown = patients.openWithoutId(doctor.auth(), Map.of("description", "Blue shirt"));
        assertThat(shares.refused(shares.ask(doctor, unknown), 409)).isEqualTo("PORTAL_NEEDS_NATIONAL_ID");
        shares.json(new VisitFixtures(mockMvc, mapper).post(doctor.auth(), "/api/v1/patients/" + unknown + "/link",
                Map.of("main_patient_id", file)), 200);
        assertThat(shares.refused(shares.ask(doctor, unknown), 409)).isEqualTo("PATIENT_FILE_LINKED");
    }

    @Test
    void anotherClinicsPatient_isTheSame404AsNone() throws Exception {
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        for (long id : List.of(file, 999_999_999L)) {
            assertThat(shares.refused(shares.ask(elsewhere, id), 404)).isEqualTo("PATIENT_NOT_FOUND");
            assertThat(shares.refused(shares.state(elsewhere, id), 404)).isEqualTo("PATIENT_NOT_FOUND");
        }
    }

    @Test
    void aNewRequestEndsTheSameDoctorsOlderOne_andNobodyElses() throws Exception {
        Member colleague = staff.active(clinic, StaffType.DOCTOR);
        shares.code(doctor, file);
        shares.code(colleague, file);
        shares.code(doctor, file);
        assertThat(jdbc.queryForList("SELECT replaced_at IS NOT NULL FROM record_share_request WHERE patient_id = ? "
                + "ORDER BY id", Boolean.class, file)).containsExactly(true, false, false);
    }

    @Test
    void twoAtTheSameMoment_leaveOneOpen() throws Exception {
        assertThat(AllergyFixtures.atOnce(() -> shares.ask(doctor, file), () -> shares.ask(doctor, file)))
                .containsExactly(201, 201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM record_share_request WHERE patient_id = ? "
                + "AND replaced_at IS NULL", Integer.class, file)).isEqualTo(1);
    }

    @Test
    void theScreenKnowsThatItWaits_untilTheTimeIsOver() throws Exception {
        assertThat(body(doctor)).isEqualTo("{\"state\":\"NONE\",\"trial\":true}");
        int logged = logged();
        String until = shares.json(shares.ask(doctor, file), 201).path("expires_at").asString();
        JsonNode state = shares.json(shares.state(doctor, file), 200);
        assertThat(state.path("state").asString()).isEqualTo("WAITING");
        assertThat(OffsetDateTime.parse(state.path("until").asString()))
                .isCloseTo(OffsetDateTime.parse(until), within(1, ChronoUnit.MILLIS));
        assertThat(body(staff.active(clinic, StaffType.DOCTOR))).as("a colleague's").isEqualTo(
                "{\"state\":\"NONE\",\"trial\":true}");

        jdbc.update("UPDATE record_share_request SET expires_at = now() WHERE patient_id = ?", file);
        assertThat(body(doctor)).isEqualTo("{\"state\":\"NONE\",\"trial\":true}");
        assertThat(logged()).isEqualTo(logged);
    }

    private String body(Member by) throws Exception {
        var response = shares.state(by, file).andReturn().getResponse();
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return response.getContentAsString();
    }

    private int requests() {
        return jdbc.queryForObject("SELECT count(*) FROM record_share_request WHERE patient_id = ?", Integer.class, file);
    }

    private int logged() {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ?", Integer.class, file);
    }
}
