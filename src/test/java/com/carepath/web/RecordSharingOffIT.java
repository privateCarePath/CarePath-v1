package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.share.OpenShare;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

import tools.jackson.databind.ObjectMapper;

/** Sharing is off unless somebody turned it on, and then nothing of it is there (SHR-12). */
@AutoConfigureMockMvc
@TestPropertySource(properties = "carepath.record-sharing=")
class RecordSharingOffIT extends IntegrationTest {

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

    private Member doctor;
    private long patient;
    private String patientToken;

    @BeforeEach
    void setUp() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        patient = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                .register(doctor.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234567");
        long account = new PortalFixtures(mockMvc, mapper, jdbc).activeAccount(doctor, patient, PortalFixtures.email(), "x");
        patientToken = "Bearer " + jwt.issuePatient(account, 0);
    }

    @Test
    void thePortalsHomeDoesntMentionIt() throws Exception {
        String home = mockMvc.perform(get("/api/v1/portal/me").header("Authorization", patientToken))
                .andReturn().getResponse().getContentAsString();
        assertThat(home).contains("\"clinics\"").doesNotContain("record_sharing");
    }

    /** Whoever calls, whatever they send, and even if a share was made while it was on. */
    @Test
    void everyAddressAnswersLikeOneThatNeverWas() throws Exception {
        long share = aShareFromWhenItWasOn();
        String nothing = body(get("/api/v1/patients/{id}/nothing-here", patient).with(doctor.auth()), 404);
        assertThat(nothing).contains("No such endpoint");
        Member nurse = new StaffFixtures(jdbc).active(doctor.facilityId(), StaffType.NURSE);
        for (Member caller : List.of(doctor, nurse)) {
            assertThat(body(post("/api/v1/patients/{id}/record-share/requests", patient).with(caller.auth()), 404))
                    .isEqualTo(nothing);
            assertThat(body(get("/api/v1/patients/{id}/record-share", patient).with(caller.auth()), 404)).isEqualTo(nothing);
            assertThat(body(get("/api/v1/patients/{id}/record-share/record", patient).with(caller.auth()), 404))
                    .isEqualTo(nothing);
        }
        for (String path : List.of("/open", "/agree", "/refuse", "/" + share + "/stop")) {
            assertThat(body(post("/api/v1/portal/record-shares" + path).header("Authorization", patientToken)
                    .contentType(MediaType.APPLICATION_JSON).content("{}"), 404)).as(path).isEqualTo(nothing);
        }
        assertThat(body(get("/api/v1/portal/record-shares").header("Authorization", patientToken), 404)).isEqualTo(nothing);
    }

    /** Of the doctor's file with itself: enough for the share to stand, and nobody could make one here. */
    private long aShareFromWhenItWasOn() {
        long share = jdbc.queryForObject("""
                WITH asked AS (INSERT INTO record_share_request (facility_id, patient_id, app_user_id, staff_role_id,
                                   doctor_licence_id, doctor_credential_version, token_hash, expires_at, used_at)
                               SELECT ?, ?, ?, ?, d.id, 0, 'hash-of-' || ?, now() + interval '5 minutes', now()
                               FROM doctor_licence d WHERE d.app_user_id = ? RETURNING *)
                INSERT INTO record_share (request_id, patient_account_id, credential_version, facility_id, patient_id,
                    app_user_id, staff_role_id, doctor_licence_id, doctor_credential_version, consent_version,
                    consent_language, expires_at)
                SELECT q.id, l.patient_account_id, 0, q.facility_id, q.patient_id, q.app_user_id, q.staff_role_id,
                       q.doctor_licence_id, 0, 'draft-1', 'AR', now() + interval '1 day'
                FROM asked q JOIN patient_account_link l ON l.patient_id = q.patient_id RETURNING id""", Long.class,
                doctor.facilityId(), patient, doctor.userId(), doctor.grantId(), patient, doctor.userId());
        assertThat(jdbc.queryForObject("SELECT count(*) " + OpenShare.STANDING + " AND s.id = ?", Integer.class, share))
                .as("it stands").isOne();
        return share;
    }

    private String body(RequestBuilder request, int status) throws Exception {
        var response = mockMvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        return response.getContentAsString().replaceAll("\"timestamp\":\"[^\"]*\"", "");
    }
}
