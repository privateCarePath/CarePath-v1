package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.pdf.PdfPrinter;
import com.carepath.portal.PortalHistoryService;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PdfTexts;
import com.carepath.support.PortalFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** A signed-in patient downloads their visits as a PDF. */
@AutoConfigureMockMvc
class PortalHistoryPdfIT extends IntegrationTest {

    private static final String PDF = "/api/v1/portal/history.pdf";
    private static final String EXPORT = "PORTAL_EXPORT_HISTORY";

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
    PortalHistoryService histories;
    @Autowired
    PdfPrinter printer;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private PortalFixtures portal;
    private VisitFixtures visits;
    private Member doctorA;
    private Member doctorB;
    private String card;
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
        doctorA = doctor("Zamalek Clinic", "Dr Hany");
        doctorB = doctor("Alexandria Clinic", "Dr Salma");
        card = PatientFixtures.nationalId(1980);
        atA = register(doctorA, card, "Mona Ali");
        atB = register(doctorB, card, "Mona Ali Hassan");
        account = portal.activeAccount(doctorA, atA, PortalFixtures.email(), "hash");
        token = jwt.issuePatient(account, 0);
    }

    @Test
    void theFile_holdsEveryLinkedClinicsVisits_newestFirst_withNotes() throws Exception {
        jdbc.update("UPDATE patient_account_link SET linked_at = now() - interval '1 day' "
                + "WHERE patient_account_id = ?", account);
        portal.link(account, atB, doctorB);
        long older = record(doctorA, atA, Map.of("diagnosis", "Hypertension", "notes", "Less salt",
                "visit_datetime", "2026-11-01T09:00:00Z"));
        amend(older, "Migraine", "Results came back");
        record(doctorB, atB, Map.of("diagnosis", "Eczema", "visit_datetime", "2026-11-20T09:00:00Z"));

        MockHttpServletResponse response = download("EN").andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();

        assertThat(response.getHeader("Content-Disposition")).isEqualTo("attachment; filename=\"carepath-visits-"
                + LocalDate.now(ZoneId.of("Africa/Cairo")) + ".pdf\"");
        assertThat(PdfTexts.of(response.getContentAsByteArray())).containsSubsequence("Mona Ali Hassan · born ",
                "2 visits · 2 clinics", "Alexandria Clinic · Dr Salma", "Eczema", "Zamalek Clinic · Dr Hany",
                "Hypertension", "Less salt", "Corrected", "Migraine", "Rest for a week", "Results came back");
    }

    @Test
    void withoutALanguage_theFileIsArabic() throws Exception {
        visits.record(doctorA.auth(), atA, "Flu");
        byte[] file = mockMvc.perform(get(PDF).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(PdfTexts.of(file)).contains("نسخة المريض", "Flu");
        assertThat(text("AR")).contains("نسخة المريض");
    }

    @Test
    void hiddenWithdrawnAndUnlinkedVisits_areLeftOut() throws Exception {
        visits.record(doctorA.auth(), atA, "Shown");
        record(doctorA, atA, Map.of("diagnosis", "Hidden", "patient_visible", false));
        voidVisit(visits.record(doctorA.auth(), atA, "Voided"));
        long reported = visits.record(doctorA.auth(), atA, "Reported");
        dispute(reported, "I_DID_NOT_ATTEND", "Never went");
        voidVisit(reported);
        visits.record(doctorB.auth(), atB, "Unlinked");
        Member doctorC = doctor("Giza Clinic", "Dr Aya");
        long atC = register(doctorC, card, "Mona Ali");
        portal.link(account, atC, doctorC);
        visits.record(doctorC.auth(), atC, "Removed");
        portal.remove(staff.active(doctorC.facilityId(), StaffType.ADMIN), atC, "Asked to leave")
                .andExpect(status().isOk());

        assertThat(text("EN")).contains("Shown", "1 visit · 1 clinic").doesNotContain("Hidden", "Voided", "Reported",
                "Never went", "Unlinked", "Alexandria", "Removed", "Giza");
    }

    @Test
    void aWithdrawnOriginal_leavesOnlyItsCorrection() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Hypertension");
        dispute(visit, "ATTENDED_BUT_CONTENT_WRONG", null);
        amend(visit, "Migraine", "Results came back");
        voidVisit(visit);

        assertThat(text("EN")).contains("Migraine", "Reason for the correction: Results came back", "1 visit")
                .doesNotContain("Hypertension");
    }

    @Test
    void aReportedVisit_showsTheReportAndTheReply() throws Exception {
        long visit = visits.record(doctorA.auth(), atA, "Migraine");
        dispute(visit, "OTHER", "Wrong dose");
        visits.post(staff.active(doctorA.facilityId(), StaffType.ADMIN).auth(),
                "/api/v1/visits/" + visit + "/dispute/responses", Map.of("body", "We are checking"))
                .andExpect(status().isCreated());

        assertThat(text("EN")).containsSubsequence("Migraine", "The patient reported a problem with this visit",
                "Something else", "Wrong dose", "The clinic answered", "We are checking");
    }

    @Test
    void anEmergencyVisit_ofALinkedFile_isIncluded() throws Exception {
        long emergency = patients.openWithoutId(doctorA.auth(), Map.of());
        record(doctorA, emergency, Map.of("diagnosis", "Head injury", "notes", "Watch for vomiting"));
        assertThat(text("EN")).doesNotContain("Head injury");

        visits.post(doctorA.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", atA))
                .andExpect(status().isOk());

        assertThat(text("EN")).contains("Head injury", "Watch for vomiting", "1 visit · 1 clinic");
        assertThat(portal.auditRows(atA, EXPORT)).isEqualTo(2);
        assertThat(portal.auditRows(emergency, EXPORT)).isZero();
    }

    @Test
    void anotherPatientsVisits_areNotThere() throws Exception {
        long stranger = register(doctorA, PatientFixtures.nationalId(1981), "Sara Omar");
        visits.record(doctorA.auth(), stranger, "Not Mona's");

        assertThat(text("EN")).contains("Mona Ali", "No visits to show yet.").doesNotContain("Not Mona's", "Sara");
        assertThat(portal.auditRows(stranger, EXPORT)).isZero();
    }

    @Test
    void eachDownload_isLoggedOncePerLinkedFile() throws Exception {
        download("EN").andExpect(status().isOk());
        assertThat(portal.auditRows(atA, EXPORT)).as("a history without visits was read too").isOne();
        assertThat(portal.auditRows(atB, EXPORT)).as("not linked").isZero();

        portal.link(account, atB, doctorB);
        download("EN").andExpect(status().isOk());
        assertThat(portal.auditRows(atA, EXPORT)).isEqualTo(2);
        assertThat(portal.auditRows(atB, EXPORT)).isOne();
        assertThat(portal.auditRows(atA, "PORTAL_VIEW_HISTORY")).isZero();
    }

    @Test
    void noIdNumber() throws Exception {
        visits.record(doctorA.auth(), atA, "Flu");
        for (String language : List.of("AR", "EN")) {
            MockHttpServletResponse response = download(language).andReturn().getResponse();
            byte[] file = response.getContentAsByteArray();
            assertThat(PdfTexts.of(file)).contains("Flu").doesNotContain(card);
            assertThat(new String(file, StandardCharsets.ISO_8859_1)).doesNotContain(card);
            assertThat(response.getHeaderNames()).allSatisfy(
                    name -> assertThat(response.getHeaders(name)).noneMatch(value -> value.contains(card)));
        }
    }

    @Test
    void staffAndPlatformTokens_are403() throws Exception {
        mockMvc.perform(get(PDF).with(doctorA.auth())).andExpect(status().isForbidden());
        mockMvc.perform(get(PDF).with(staff.active(doctorA.facilityId(), StaffType.ADMIN).auth()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(PDF).with(platformAdmin(1L))).andExpect(status().isForbidden());
    }

    @Test
    void noToken_is401() throws Exception {
        mockMvc.perform(get(PDF)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FR", "en", "../EN"})
    void anUnknownLanguage_is400(String language) throws Exception {
        download(language).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        assertThat(portal.auditRows(atA, EXPORT)).isZero();
    }

    @Test
    void theSixthDownload_is429_andLeavesNoRow() throws Exception {
        for (int i = 0; i < 5; i++) {
            download("EN").andExpect(status().isOk());
        }

        download("EN").andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("PORTAL_PDF_RATE_LIMITED"))
                .andExpect(header().doesNotExist("Content-Disposition"));
        assertThat(portal.auditRows(atA, EXPORT)).isEqualTo(5);
        mockMvc.perform(get("/api/v1/portal/visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void tooLong_is409_andLeavesNoRow() throws Exception {
        insertVisits(100);
        assertThat(history()).as("exactly a million characters").isEqualTo(100);
        insertVisits(1);
        int before = portal.auditRows(atA, EXPORT);

        download("EN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_HISTORY_TOO_LONG"))
                .andExpect(jsonPath("$.message").value(containsString("too long")));
        assertThat(portal.auditRows(atA, EXPORT)).isEqualTo(before);
    }

    /** Printing takes seconds for a long history, and a transaction would hold a database connection. */
    @Test
    void printing_runsOutsideATransaction() throws Exception {
        List<Boolean> inTransaction = new ArrayList<>();
        withPrinter(new PdfPrinter() {
            @Override
            public byte[] print(Document page, boolean rightToLeft) {
                inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                return new byte[] {1};
            }

            @Override
            public boolean hasGlyph(int codePoint) {
                return true;
            }
        }, () -> download("EN").andExpect(status().isOk()));

        assertThat(inTransaction).containsExactly(false);
    }

    /** How many visits the history holds, without printing them. */
    private int history() throws Exception {
        int[] visitCount = {0};
        withPrinter(new PdfPrinter() {
            @Override
            public byte[] print(Document page, boolean rightToLeft) {
                var blocks = page.getElementsByTagName("div");
                for (int i = 0; i < blocks.getLength(); i++) {
                    if ("visit".equals(((Element) blocks.item(i)).getAttribute("class"))) {
                        visitCount[0]++;
                    }
                }
                return new byte[] {1};
            }

            @Override
            public boolean hasGlyph(int codePoint) {
                return true;
            }
        }, () -> download("EN").andExpect(status().isOk()));
        return visitCount[0];
    }

    private void withPrinter(PdfPrinter other, Check check) throws Exception {
        PortalHistoryService service = AopTestUtils.getUltimateTargetObject(histories);
        ReflectionTestUtils.setField(service, "printer", other);
        try {
            check.run();
        } finally {
            ReflectionTestUtils.setField(service, "printer", printer);
        }
    }

    private interface Check {
        void run() throws Exception;
    }

    private void insertVisits(int count) {
        jdbc.update("INSERT INTO visit (facility_id, patient_id, doctor_id, visit_datetime, notes) "
                + "SELECT ?, ?, ?, now(), repeat('x', 10000) FROM generate_series(1, ?)",
                doctorA.facilityId(), atA, doctorA.userId(), count);
    }

    private String text(String language) throws Exception {
        return PdfTexts.of(download(language).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray());
    }

    /** As the portal asks: a file, or a refusal it can read. */
    private ResultActions download(String language) throws Exception {
        return mockMvc.perform(get(PDF).param("lang", language).header("Authorization", "Bearer " + token)
                .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_JSON));
    }

    private Member doctor(String clinicName, String name) {
        long clinic = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", clinicName, clinic);
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        jdbc.update("UPDATE app_user SET full_name = ? WHERE id = ?", name, doctor.userId());
        return doctor;
    }

    private long register(Member at, String nationalId, String name) throws Exception {
        return patients.register(staff.active(at.facilityId(), StaffType.RECEPTIONIST).auth(), nationalId, name,
                "01001234567");
    }

    private long record(Member doctor, long patient, Map<String, Object> body) throws Exception {
        return portal.json(visits.post(doctor.auth(), "/api/v1/patients/" + patient + "/visits", body)
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
    }

    private void amend(long visit, String diagnosis, String reason) throws Exception {
        visits.post(doctorA.auth(), "/api/v1/visits/" + visit + "/amend",
                Map.of("diagnosis", diagnosis, "notes", "Rest for a week", "amendment_reason", reason))
                .andExpect(status().is2xxSuccessful());
    }

    private void voidVisit(long visit) throws Exception {
        visits.post(staff.active(doctorA.facilityId(), StaffType.ADMIN).auth(), "/api/v1/visits/" + visit + "/void",
                Map.of("reason", "Wrong file")).andExpect(status().is2xxSuccessful());
    }

    private void dispute(long visit, String reason, String detail) throws Exception {
        var body = mapper.createObjectNode().put("reason", reason).put("detail", detail);
        mockMvc.perform(post("/api/v1/portal/visits/" + visit + "/dispute").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
    }
}
