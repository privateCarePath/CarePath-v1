package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.ShareFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * The portal and the shared record have their own queries. This holds them together: a share of every clinic is
 * the patient's PDF, visit by visit (SHR-6).
 */
@AutoConfigureMockMvc
class SharedRecordParityIT extends IntegrationTest {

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

    private VisitFixtures visits;
    private ShareFixtures shares;
    private long account;

    @Test
    void aShareOfEveryClinic_isThePatientsPdf() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        PortalFixtures portal = new PortalFixtures(mockMvc, mapper, jdbc);
        PatientFixtures patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        visits = new VisitFixtures(mockMvc, mapper);
        shares = new ShareFixtures(mockMvc, mapper, jdbc, jwt);
        String nationalId = PatientFixtures.nationalId(1980);
        List<Member> doctors = new ArrayList<>();
        List<Long> files = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Member doctor = staff.active(staff.verifiedClinic(), StaffType.DOCTOR);
            doctors.add(doctor);
            files.add(patients.register(doctor.auth(), nationalId, "Mona Ali", "01001234567"));
        }
        account = portal.activeAccount(doctors.get(0), files.get(0), PortalFixtures.email(), "x");
        portal.link(account, files.get(1), doctors.get(1));
        for (int i = 0; i < 2; i++) {
            everyKindOfVisit(staff, doctors.get(i), files.get(i));
        }

        shares.shared(doctors.get(2), files.get(2), account,
                List.of(doctors.get(0).facilityId(), doctors.get(1).facilityId()));
        JsonNode record = shares.json(shares.read(doctors.get(2), files.get(2)), 200);
        List<String> shared = record.path("clinics").valueStream()
                .flatMap(clinic -> clinic.path("visits").valueStream().map(visit -> line(visit))).sorted().toList();
        List<String> pdf = portalVisits.history(account).visits().stream().map(SharedRecordParityIT::line).sorted().toList();
        assertThat(pdf).hasSize(12);
        assertThat(shared).isEqualTo(pdf);
    }

    private void everyKindOfVisit(StaffFixtures staff, Member doctor, long file) throws Exception {
        Member admin = staff.active(doctor.facilityId(), StaffType.ADMIN);
        String c = "c" + doctor.facilityId() + " ";
        visits.record(doctor.auth(), file, c + "plain");
        created(visits.post(doctor.auth(), "/api/v1/patients/" + file + "/visits",
                Map.of("diagnosis", c + "hidden", "patient_visible", false)));
        long twice = visits.record(doctor.auth(), file, c + "corrected twice");
        amend(doctor, amend(doctor, twice, c + "first"), c + "second");
        withdraw(admin, visits.record(doctor.auth(), file, c + "withdrawn"));

        long reported = visits.record(doctor.auth(), file, c + "reported");
        review(reported, "dispute", Map.of("reason", "OTHER", "detail", "not me"));
        created(visits.post(doctor.auth(), "/api/v1/visits/" + reported + "/dispute/responses", Map.of("body", "it was")));
        long fixed = visits.record(doctor.auth(), file, c + "reported and corrected");
        review(fixed, "dispute", Map.of("reason", "NOT_THIS_DOCTOR"));
        amend(doctor, fixed, c + "corrected after the report");
        long takenBack = visits.record(doctor.auth(), file, c + "reported, correction withdrawn");
        review(takenBack, "dispute", Map.of("reason", "NOT_THIS_DOCTOR"));
        withdraw(admin, amend(doctor, takenBack, c + "a wrong correction"));
        long gone = visits.record(doctor.auth(), file, c + "reported and withdrawn");
        review(gone, "dispute", Map.of("reason", "I_DID_NOT_ATTEND"));
        withdraw(admin, gone);
        long orphan = visits.record(doctor.auth(), file, c + "withdrawn, its correction stands");
        amend(doctor, orphan, c + "stands alone");
        withdraw(admin, orphan);
    }

    private long amend(Member doctor, long visit, String diagnosis) throws Exception {
        return created(visits.post(doctor.auth(), "/api/v1/visits/" + visit + "/amend",
                Map.of("diagnosis", diagnosis, "notes", "n", "amendment_reason", "why " + diagnosis)));
    }

    private void withdraw(Member admin, long visit) throws Exception {
        assertThat(visits.post(admin.auth(), "/api/v1/visits/" + visit + "/void", Map.of("reason", "Wrong"))
                .andReturn().getResponse().getStatus()).isLessThan(300);
    }

    private void review(long visit, String how, Map<String, Object> body) throws Exception {
        assertThat(mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/portal/visits/" + visit + "/" + how)
                .header("Authorization", shares.bearer(account)).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))).andReturn().getResponse().getStatus()).isEqualTo(201);
    }

    private long created(org.springframework.test.web.servlet.ResultActions answer) throws Exception {
        return shares.json(answer, 201).path("id").asLong();
    }

    // --- one visit as one line, from either side ---------------------------------------------------

    private static String line(PortalVisitResponse v) {
        return String.join("|", Stream.concat(Stream.of(v.doctorName(), v.doctorSpecialty(), text(v.departmentName()),
                v.visitDatetime().toInstant().toString(), text(v.diagnosis()), text(v.notes()), text(v.correctionReason()),
                report(v.review())), v.corrections().stream().map(SharedRecordParityIT::correction)).toList());
    }

    private static String correction(PortalCorrection c) {
        return String.join(",", text(c.diagnosis()), text(c.notes()), text(c.reason()), report(c.review()));
    }

    private static String report(PortalReview r) {
        return r == null ? "" : r.reason() + ":" + text(r.detail()) + r.answers().stream()
                .map(a -> a.kind() + "=" + text(a.body())).toList();
    }

    private static String line(JsonNode v) {
        return String.join("|", Stream.concat(Stream.of(text(v, "doctor_name"), text(v, "doctor_specialty"),
                text(v, "department_name"), java.time.OffsetDateTime.parse(text(v, "visit_datetime")).toInstant().toString(),
                text(v, "diagnosis"), text(v, "notes"), text(v, "correction_reason"), report(v.path("report"))),
                v.path("corrections").valueStream().map(c -> String.join(",", text(c, "diagnosis"), text(c, "notes"),
                        text(c, "reason"), report(c.path("report"))))).toList());
    }

    private static String report(JsonNode r) {
        return r.isMissingNode() ? "" : text(r, "reason") + ":" + text(r, "detail") + r.path("answers").valueStream()
                .map(a -> text(a, "kind") + "=" + text(a, "body")).toList();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString("");
    }
}
