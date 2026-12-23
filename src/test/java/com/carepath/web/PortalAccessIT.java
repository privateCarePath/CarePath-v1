package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** The desk checks the card, then a doctor gives the patient their link (POR-1 to POR-4). */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PortalAccessIT extends IntegrationTest {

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
    private PatientFixtures patients;
    private PortalFixtures portal;
    private Member deskA;
    private Member deskB;
    private Member doctorA;
    private Member doctorB;
    private String card;
    private long atA;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        deskA = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        deskB = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        doctorA = staff.active(deskA.facilityId(), StaffType.DOCTOR);
        doctorB = staff.active(deskB.facilityId(), StaffType.DOCTOR);
        card = PatientFixtures.nationalId(1980);
        atA = patients.register(deskA.auth(), card, "Mona Ali", "01001234567");
    }

    /** The same person's file at clinic B: found by the same card. */
    private long atB() throws Exception {
        long atB = patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
        assertThat(portal.personOf(atB)).isEqualTo(portal.personOf(atA));
        return atB;
    }

    @Test
    void status_forANewPatient_saysNoAccess() throws Exception {
        portal.status(deskA, atA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access").value("NONE"))
                .andExpect(jsonPath("$.identity_verified").value(false))
                .andExpect(jsonPath("$.identity_verified_clinic").doesNotExist())
                .andExpect(jsonPath("$.card_checked_until").doesNotExist())
                .andExpect(jsonPath("$.setup_link_expires_at").doesNotExist());
    }

    /** Only a doctor may read visits, so nobody else may hold a link that opens them. */
    @Test
    void checkCard_verifies_andNeverReturnsALink() throws Exception {
        String clinic = jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, deskA.facilityId());
        String body = portal.checkCard(deskA, atA, card)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access").value("NONE"))
                .andExpect(jsonPath("$.identity_verified").value(true))
                .andExpect(jsonPath("$.identity_verified_at").exists())
                .andExpect(jsonPath("$.identity_verified_clinic").value(clinic))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("setup_link").doesNotContain("token=");
        var json = mapper.readTree(body);
        assertThat(OffsetDateTime.parse(json.path("card_checked_until").asText()))
                .isEqualTo(OffsetDateTime.parse(json.path("identity_verified_at").asText()).plusHours(24));
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
        assertThat(portal.auditRows(atA, "LINK_PATIENT_ACCOUNT")).isZero();
    }

    @Test
    void giveLink_afterTheCheck_returnsTheLinkOnce_andNamesTheDoctor() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        var given = portal.giveLink(doctorA, atA)
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.setup_link").value(containsString("/portal/setup#token=")))
                .andExpect(jsonPath("$.expires_at").exists());
        String link = portal.json(given).path("setup_link").asText();
        String raw = link.substring(link.indexOf('=') + 1);

        String after = portal.status(deskA, atA)
                .andExpect(jsonPath("$.access").value("SETUP_LINK_GIVEN"))
                .andExpect(jsonPath("$.setup_link_expires_at").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(after).doesNotContain(raw);
        var token = jdbc.queryForMap("SELECT token_hash, created_by_staff_role_id FROM patient_setup_token "
                + "WHERE patient_id = ?", atA);
        assertThat((String) token.get("token_hash")).isNotEqualTo(raw).hasSize(64);
        assertThat(token.get("created_by_staff_role_id")).isEqualTo(doctorA.grantId());
        assertThat(portal.activeLinks(atA)).isZero();
        assertThat(jdbc.queryForList("SELECT user_id FROM access_log WHERE patient_id = ? "
                + "AND action = 'LINK_PATIENT_ACCOUNT'", Long.class, atA)).containsExactly(doctorA.userId());
    }

    private void refusedForTheCard(Member doctor, long patient) throws Exception {
        portal.giveLink(doctor, patient)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PORTAL_CARD_CHECK_NEEDED"));
        assertThat(portal.openTokens(portal.personOf(patient))).isZero();
        assertThat(portal.auditRows(patient, "LINK_PATIENT_ACCOUNT")).isZero();
    }

    private void lastCheckWas(String ago) {
        jdbc.update("UPDATE identity_verification SET created_at = now() - ?::interval WHERE person_id = ?",
                ago, portal.personOf(atA));
    }

    @Test
    void giveLink_withoutACheck_is409() throws Exception {
        refusedForTheCard(doctorA, atA);
    }

    @Test
    void giveLink_worksFor24HoursAfterTheCheck() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        lastCheckWas("24 hours 1 minute");
        refusedForTheCard(doctorA, atA);
        portal.status(doctorA, atA)
                .andExpect(jsonPath("$.card_checked_until").doesNotExist())
                .andExpect(jsonPath("$.identity_verified").value(true));
        lastCheckWas("23 hours");
        portal.status(doctorA, atA).andExpect(jsonPath("$.card_checked_until").exists());
        portal.giveLink(doctorA, atA).andExpect(status().isOk());
    }

    @Test
    void giveLink_afterALaterMismatch_is409_untilTheCardMatchesAgain() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        portal.checkCard(deskA, atA, PatientFixtures.nationalId(1975)).andExpect(status().isConflict());
        refusedForTheCard(doctorA, atA);
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        portal.giveLink(doctorA, atA).andExpect(status().isOk());
    }

    @Test
    void giveLink_ignoresAnotherClinicsCheck() throws Exception {
        long atB = atB();
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        refusedForTheCard(doctorB, atB);
        portal.status(doctorB, atB).andExpect(jsonPath("$.card_checked_until").doesNotExist());
        // Nor can another clinic's mistyped number stop this one.
        portal.checkCard(deskB, atB, PatientFixtures.nationalId(1975)).andExpect(status().isConflict());
        portal.giveLink(doctorA, atA).andExpect(status().isOk());
    }

    @Test
    void anOwnerWhoIsAlsoADoctor_doesBothSteps() throws Exception {
        Member owner = staff.active(deskA.facilityId(), StaffType.ADMIN);
        long doctorGrant = jdbc.queryForObject("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, "
                + "status, specialty) VALUES (?, ?, ?, 'DOCTOR', 'ACTIVE', 'Dermatology') RETURNING id", Long.class,
                owner.personId(), owner.facilityId(), owner.userId());
        portal.checkCard(owner, atA, card).andExpect(status().isOk());
        portal.giveLink(new Member(owner.facilityId(), owner.personId(), owner.userId(), doctorGrant, StaffType.DOCTOR), atA)
                .andExpect(status().isOk());
    }

    @Test
    void theOldDeskEndpoint_isGone() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access", atA).with(deskA.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"national_id\":\"" + card + "\"}"))
                .andExpect(status().isMethodNotAllowed());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void checkCard_withAnotherCard_is409_andCreatesNothing() throws Exception {
        portal.checkCard(deskA, atA, PatientFixtures.nationalId(1975))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NATIONAL_ID_MISMATCH"));
        long person = portal.personOf(atA);
        assertThat(portal.accounts(person)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_verification WHERE person_id = ? "
                + "AND outcome = 'MISMATCH'", Integer.class, person)).isEqualTo(1);
        assertThat(portal.auditRows(atA, "LINK_PATIENT_ACCOUNT")).isZero();
    }

    @Test
    void giveLink_again_supersedesTheFirstLink() throws Exception {
        portal.setupToken(deskA, atA, card);
        portal.setupToken(deskA, atA, card);
        assertThat(jdbc.queryForList("SELECT superseded_at IS NOT NULL FROM patient_setup_token WHERE patient_id = ? "
                + "ORDER BY id", Boolean.class, atA)).containsExactly(true, false);
    }

    /**
     * Only the patient can add a clinic to an account, so the desk and the doctor see the same for
     * everyone and never learn that an account exists. The old answer "yes, link it" is refused.
     */
    @Test
    void bothSteps_forAnActiveAccountElsewhere_looksLikeANewPatient_andLinksNothing() throws Exception {
        String email = PortalFixtures.email();
        portal.activeAccount(deskA, atA, email, "hash");
        long atB = atB();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access/card-check", atB)
                        .with(deskB.auth()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("national_id", card,
                                "account_choice", "LINK_EXISTING"))))
                .andExpect(status().isBadRequest());
        String checked = portal.checkCard(deskB, atB, card).andExpect(status().isOk())
                .andExpect(jsonPath("$.access").value("NONE")).andReturn().getResponse().getContentAsString();
        assertThat(checked).doesNotContain(email.substring(email.indexOf('@')));
        String body = portal.giveLink(doctorB, atB).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> fields = new ArrayList<>();
        mapper.readTree(body).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("setup_link", "expires_at");
        assertThat(body).doesNotContain(email.substring(email.indexOf('@')));
        assertThat(portal.activeLinks(atB)).isZero();
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
        assertThat(portal.auditRows(atB, "LINK_PATIENT_ACCOUNT")).isEqualTo(1);
        portal.status(deskB, atB).andExpect(jsonPath("$.access").value("SETUP_LINK_GIVEN"));
    }

    @Test
    void giveLink_atASecondClinicBeforeSetup_leavesOnlyTheNewestLinkOpen() throws Exception {
        portal.setupToken(deskA, atA, card);
        portal.setupToken(deskB, atB(), card);
        assertThat(portal.openTokens(portal.personOf(atA))).isEqualTo(1);
        portal.status(deskA, atA).andExpect(jsonPath("$.access").value("NONE"));
    }

    @Test
    void giveLink_forAPatientLinkedHere_givesAFreshSetupLink_andKeepsTheLink() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.checkCard(deskA, atA, card).andExpect(jsonPath("$.access").value("LINKED"));
        portal.giveLink(doctorA, atA).andExpect(jsonPath("$.setup_link").exists());
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
        portal.status(deskA, atA)
                .andExpect(jsonPath("$.access").value("LINKED"))
                .andExpect(jsonPath("$.setup_link_expires_at").exists());
    }

    @Test
    void status_doesNotRevealAnAccountAtAnotherClinic() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.status(deskB, atB()).andExpect(jsonPath("$.access").value("NONE"));
    }

    @Test
    void bothSteps_forAPassportPatient_are409_andTouchNothing() throws Exception {
        long passport = patients.registerByPassport(deskA.auth(), "A" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 9).toUpperCase(), "John Smith", "01001234567");
        portal.checkCard(deskA, passport, PatientFixtures.nationalId(1980))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_NEEDS_NATIONAL_ID"));
        portal.giveLink(doctorA, passport)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_NEEDS_NATIONAL_ID"));
        long person = portal.personOf(passport);
        assertThat(jdbc.queryForObject("SELECT national_id_hash FROM person WHERE id = ?", String.class, person)).isNull();
        assertThat(portal.accounts(person)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_verification WHERE person_id = ?",
                Integer.class, person)).isZero();
    }

    @Test
    void giveLink_atTwoClinicsAtOnce_makesOneAccountAndOneOpenLink() throws Exception {
        for (int round = 0; round < 10; round++) {
            card = PatientFixtures.nationalId(1980);
            atA = patients.register(deskA.auth(), card, "Mona Ali", "01001234567");
            long atB = patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
            portal.checkCard(deskA, atA, card).andExpect(status().isOk());
            portal.checkCard(deskB, atB, card).andExpect(status().isOk());
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> giveAfter(start, doctorA, atA)),
                        pool.submit(() -> giveAfter(start, doctorB, atB)));
                start.countDown();
                for (Future<Integer> call : calls) {
                    assertThat(call.get(30, TimeUnit.SECONDS)).as("round " + round).isEqualTo(200);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(portal.accounts(portal.personOf(atA))).as("round " + round).isEqualTo(1);
            assertThat(portal.openTokens(portal.personOf(atA))).as("round " + round).isEqualTo(1);
        }
    }

    private int giveAfter(CountDownLatch start, Member doctor, long patient) throws Exception {
        start.await();
        return portal.giveLink(doctor, patient).andReturn().getResponse().getStatus();
    }

    @Test
    void anAdminWithNoOtherRole_mayCheckTheCard_butNotGiveTheLinkOrReadTheFile() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.checkCard(admin, atA, card).andExpect(status().isOk());
        portal.giveLink(admin, atA).andExpect(status().isForbidden());
        portal.status(admin, atA).andExpect(status().isForbidden());
    }

    @Test
    void giveLink_byReceptionOrANurse_is403() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        portal.giveLink(deskA, atA).andExpect(status().isForbidden());
        portal.giveLink(staff.active(deskA.facilityId(), StaffType.NURSE), atA).andExpect(status().isForbidden());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void giveLink_byADoctorRevokedSinceSigningIn_is403() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctorA.grantId());
        portal.giveLink(doctorA, atA)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void checkCard_byADoctorOrANurse_is403() throws Exception {
        portal.checkCard(doctorA, atA, card)
                .andExpect(status().isForbidden());
        portal.checkCard(staff.active(deskA.facilityId(), StaffType.NURSE), atA, card)
                .andExpect(status().isForbidden());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void checkCard_byAReceptionistRevokedSinceSigningIn_is403() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", deskA.grantId());
        portal.checkCard(deskA, atA, card).andExpect(status().isForbidden());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void bothSteps_forAnotherClinicsPatient_are404() throws Exception {
        portal.checkCard(deskA, atA, card).andExpect(status().isOk());
        portal.checkCard(deskB, atA, card)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        portal.giveLink(doctorB, atA)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
    }

    @Test
    void status_forAnotherClinicsPatient_is404() throws Exception {
        portal.status(deskB, atA)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
    }

    @Test
    void remove_unlinksThisClinicOnly_andAuditsIt() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        long account = portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        long atB = atB();
        portal.link(account, atB, deskB);

        portal.remove(admin, atA, "  Wrong patient ")
                .andExpect(status().isOk()).andExpect(jsonPath("$.access").value("NONE"));

        var row = jdbc.queryForMap("SELECT * FROM patient_account_link WHERE patient_id = ?", atA);
        assertThat(row.get("unlinked_at")).isNotNull();
        assertThat(row.get("unlinked_by_staff_role_id")).isEqualTo(admin.grantId());
        assertThat(row.get("unlink_reason")).isEqualTo("Wrong patient");
        assertThat(portal.activeLinks(atB)).isEqualTo(1);
        assertThat(portal.auditRows(atA, "UNLINK_PATIENT_ACCOUNT")).isEqualTo(1);
    }

    @Test
    void remove_cancelsThisClinicsOpenSetupLink() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.setupToken(deskA, atA, card);
        portal.remove(admin, atA, "Given by mistake")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access").value("NONE"))
                .andExpect(jsonPath("$.setup_link_expires_at").doesNotExist());
        assertThat(portal.openTokens(portal.personOf(atA))).isZero();
    }

    @Test
    void remove_leavesAnotherClinicsOpenSetupLink() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.setupToken(deskB, atB(), card);
        portal.remove(admin, atA, "Asked to leave").andExpect(status().isOk());
        assertThat(portal.activeLinks(atA)).isZero();
        assertThat(portal.openTokens(portal.personOf(atA))).isEqualTo(1);
    }

    @Test
    void remove_whenNothingWasGiven_is404_PORTAL_NOT_LINKED() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.remove(admin, atA, "Mistake")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PORTAL_NOT_LINKED"));
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.remove(admin, atA, "Mistake").andExpect(status().isOk());
        portal.remove(admin, atA, "Mistake")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PORTAL_NOT_LINKED"));
    }

    @Test
    void remove_byReception_is403() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.remove(deskA, atA, "Mistake").andExpect(status().isForbidden());
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
    }

    @Test
    void remove_byAnAdminRevokedSinceSigningIn_is403() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", admin.grantId());
        portal.remove(admin, atA, "Mistake").andExpect(status().isForbidden());
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
    }

    @Test
    void remove_withoutAReason_is400() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.remove(admin, atA, "   ").andExpect(status().isBadRequest());
        portal.remove(admin, atA, "x".repeat(501)).andExpect(status().isBadRequest());
    }

    @Test
    void remove_forAnotherClinicsPatient_is404() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.remove(staff.active(deskB.facilityId(), StaffType.ADMIN), atA, "Mistake")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
    }

    /** Registering a number is not a card check, so it must not tell a desk who else treats the patient. */
    @Test
    void status_doesNotNameAnotherClinicThatCheckedTheCard() throws Exception {
        portal.setupToken(deskA, atA, card);
        String clinic = jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, deskA.facilityId());
        Member stranger = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        jdbc.update("UPDATE facility SET name = ? WHERE id = ?", "Elsewhere " + UUID.randomUUID(), stranger.facilityId());
        long there = patients.register(stranger.auth(), card, "Mona Ali", "01001234560");
        String body = portal.status(stranger, there)
                .andExpect(jsonPath("$.identity_verified").value(true))
                .andExpect(jsonPath("$.identity_verified_at").doesNotExist())
                .andExpect(jsonPath("$.identity_verified_clinic").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(clinic);
    }

    @Test
    void neitherTheCardNorTheLinkIsLogged(CapturedOutput output) throws Exception {
        String raw = portal.setupToken(deskA, atA, card);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/patients/{id}/portal-access/card-check", atA).with(deskA.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"national_id\":[\"" + card + "\"}"))
                .andExpect(status().isBadRequest());
        assertThat(output.getAll()).doesNotContain(card).doesNotContain(raw);
    }
}
