package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.concurrent.CompletableFuture;

import com.carepath.audit.AccessLogWriter;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** POR-11: a clinic linked while the patient's list is being read is either logged or not shown. */
@AutoConfigureMockMvc
class PortalVisitsSnapshotIT extends IntegrationTest {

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
    @MockitoSpyBean
    AccessLogWriter accessLog;

    @Test
    void aClinicLinkedBetweenTheTwoReads_isNotShownWithoutALogRow() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        VisitFixtures visits = new VisitFixtures(mockMvc, mapper);
        Member doctorA = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        Member doctorB = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
        String card = PatientFixtures.nationalId(1980);
        long atA = register(patients, staff, doctorA, card);
        long atB = register(patients, staff, doctorB, card);
        visits.record(doctorA.auth(), atA, "Flu");
        visits.record(doctorB.auth(), atB, "Eczema");
        long account = portal.activeAccount(doctorA, atA, PortalFixtures.email(), "hash");
        String token = "Bearer " + jwt.issuePatient(account, 0);

        // The rows are written after the links are read and before the visits are. Another request, on its
        // own connection, commits the link right there.
        doAnswer(call -> {
            CompletableFuture.runAsync(() -> portal.link(account, atB, doctorB)).join();
            return call.callRealMethod();
        }).doCallRealMethod().when(AopTestUtils.<AccessLogWriter>getUltimateTargetObject(accessLog))
                .recordPatientAccess(any(), anyLong(), any());

        assertThat(list(token)).contains("Flu").doesNotContain("Eczema");
        assertThat(rows(atB)).isZero();

        assertThat(list(token)).contains("Flu").contains("Eczema");
        assertThat(rows(atB)).isEqualTo(1);
    }

    private static long register(PatientFixtures patients, StaffFixtures staff, Member at, String card) throws Exception {
        return patients.register(staff.active(at.facilityId(), StaffType.RECEPTIONIST).auth(), card, "Mona Ali",
                "01001234567");
    }

    private String list(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
    }

    private int rows(long patient) {
        return jdbc.queryForObject("SELECT count(*) FROM access_log WHERE patient_id = ? AND actor_type = 'PATIENT'",
                Integer.class, patient);
    }
}
