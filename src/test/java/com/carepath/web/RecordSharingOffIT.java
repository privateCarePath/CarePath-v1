package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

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
}
