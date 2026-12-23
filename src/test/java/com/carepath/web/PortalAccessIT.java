package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** The desk checks the card and gives portal access (POR-1 to POR-4). */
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
    private String card;
    private long atA;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        portal = new PortalFixtures(mockMvc, mapper, jdbc);
        deskA = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        deskB = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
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
                .andExpect(jsonPath("$.setup_link_expires_at").doesNotExist());
    }

    @Test
    void give_withTheRightCard_verifiesAndReturnsASetupLinkOnce() throws Exception {
        var given = portal.give(deskA, atA, card, null)
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.outcome").value("SETUP_LINK"))
                .andExpect(jsonPath("$.setup_link").value(containsString("/portal/setup#token=")))
                .andExpect(jsonPath("$.expires_at").exists())
                .andExpect(jsonPath("$.masked_email").doesNotExist());
        String link = portal.json(given).path("setup_link").asText();
        String raw = link.substring(link.indexOf('=') + 1);

        String clinic = jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, deskA.facilityId());
        String after = portal.status(deskA, atA)
                .andExpect(jsonPath("$.access").value("SETUP_LINK_GIVEN"))
                .andExpect(jsonPath("$.setup_link_expires_at").exists())
                .andExpect(jsonPath("$.identity_verified").value(true))
                .andExpect(jsonPath("$.identity_verified_at").exists())
                .andExpect(jsonPath("$.identity_verified_clinic").value(clinic))
                .andReturn().getResponse().getContentAsString();
        assertThat(after).doesNotContain(raw);
        assertThat(jdbc.queryForList("SELECT token_hash FROM patient_setup_token WHERE patient_id = ?", String.class, atA))
                .singleElement().isNotEqualTo(raw).asString().hasSize(64);
        assertThat(portal.activeLinks(atA)).isZero();
        assertThat(portal.auditRows(atA, "LINK_PATIENT_ACCOUNT")).isEqualTo(1);
    }

    @Test
    void give_withAnotherCard_is409_andCreatesNothing() throws Exception {
        portal.give(deskA, atA, PatientFixtures.nationalId(1975), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NATIONAL_ID_MISMATCH"));
        long person = portal.personOf(atA);
        assertThat(portal.accounts(person)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_verification WHERE person_id = ? "
                + "AND outcome = 'MISMATCH'", Integer.class, person)).isEqualTo(1);
        assertThat(portal.auditRows(atA, "LINK_PATIENT_ACCOUNT")).isZero();
    }

    @Test
    void give_again_supersedesTheFirstLink() throws Exception {
        portal.setupToken(deskA, atA, card, null);
        portal.setupToken(deskA, atA, card, null);
        assertThat(jdbc.queryForList("SELECT superseded_at IS NOT NULL FROM patient_setup_token WHERE patient_id = ? "
                + "ORDER BY id", Boolean.class, atA)).containsExactly(true, false);
    }

    @Test
    void give_forAnActiveAccountElsewhere_asksToConfirm_andLinksNothing() throws Exception {
        String domain = UUID.randomUUID() + ".example.test";
        portal.activeAccount(deskA, atA, "mona@" + domain, "hash");
        long atB = atB();
        portal.give(deskB, atB, card, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CONFIRM_ACCOUNT"))
                .andExpect(jsonPath("$.masked_email").value("m•••@" + domain))
                .andExpect(jsonPath("$.setup_link").doesNotExist());
        assertThat(portal.activeLinks(atB)).isZero();
        assertThat(portal.openTokens(portal.personOf(atB))).isZero();
        assertThat(portal.auditRows(atB, "LINK_PATIENT_ACCOUNT")).isZero();
    }

    @Test
    void give_linkExisting_linksThisClinic() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        long atB = atB();
        portal.give(deskB, atB, card, "LINK_EXISTING")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("LINKED"))
                .andExpect(jsonPath("$.setup_link").doesNotExist());
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
        assertThat(portal.activeLinks(atB)).isEqualTo(1);
        assertThat(portal.accounts(portal.personOf(atA))).isEqualTo(1);
        assertThat(portal.auditRows(atB, "LINK_PATIENT_ACCOUNT")).isEqualTo(1);
        portal.status(deskB, atB).andExpect(jsonPath("$.access").value("LINKED"));
    }

    @Test
    void give_linkExisting_forAnAccountNotSetUpYet_givesASetupLink() throws Exception {
        portal.setupToken(deskA, atA, card, null);
        long atB = atB();
        portal.give(deskB, atB, card, "LINK_EXISTING")
                .andExpect(jsonPath("$.outcome").value("SETUP_LINK"));
        assertThat(portal.activeLinks(atB)).isZero();
        assertThat(portal.openTokens(portal.personOf(atA))).isEqualTo(1);
    }

    @Test
    void give_newSetupLink_forAnActiveAccountElsewhere_doesNotLinkYet() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        long atB = atB();
        portal.give(deskB, atB, card, "NEW_SETUP_LINK")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SETUP_LINK"));
        assertThat(portal.activeLinks(atB)).isZero();
        assertThat(portal.activeLinks(atA)).isEqualTo(1);
    }

    @Test
    void give_forAPatientLinkedHere_givesAFreshSetupLink_andKeepsTheLink() throws Exception {
        portal.activeAccount(deskA, atA, PortalFixtures.email(), "hash");
        portal.give(deskA, atA, card, null).andExpect(jsonPath("$.outcome").value("SETUP_LINK"));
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
    void give_forAPassportPatient_is409_andTouchesNothing() throws Exception {
        long passport = patients.registerByPassport(deskA.auth(), "A" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 9).toUpperCase(), "John Smith", "01001234567");
        portal.give(deskA, passport, PatientFixtures.nationalId(1980), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PORTAL_NEEDS_NATIONAL_ID"));
        long person = portal.personOf(passport);
        assertThat(jdbc.queryForObject("SELECT national_id_hash FROM person WHERE id = ?", String.class, person)).isNull();
        assertThat(portal.accounts(person)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_verification WHERE person_id = ?",
                Integer.class, person)).isZero();
    }

    @Test
    void give_atTwoClinicsAtOnce_makesOneAccountAndOneOpenLink() throws Exception {
        for (int round = 0; round < 10; round++) {
            card = PatientFixtures.nationalId(1980);
            atA = patients.register(deskA.auth(), card, "Mona Ali", "01001234567");
            long atB = patients.register(deskB.auth(), card, "Mona Ali", "01001234567");
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> giveAfter(start, deskA, atA)),
                        pool.submit(() -> giveAfter(start, deskB, atB)));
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

    private int giveAfter(CountDownLatch start, Member desk, long patient) throws Exception {
        start.await();
        return portal.give(desk, patient, card, null).andReturn().getResponse().getStatus();
    }

    @Test
    void anAdminWithNoOtherRole_mayGive_butNotReadThePatientsFile() throws Exception {
        Member admin = staff.active(deskA.facilityId(), StaffType.ADMIN);
        portal.give(admin, atA, card, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("SETUP_LINK"));
        portal.status(admin, atA).andExpect(status().isForbidden());
    }

    @Test
    void give_byADoctorOrANurse_is403() throws Exception {
        portal.give(staff.active(deskA.facilityId(), StaffType.DOCTOR), atA, card, null)
                .andExpect(status().isForbidden());
        portal.give(staff.active(deskA.facilityId(), StaffType.NURSE), atA, card, null)
                .andExpect(status().isForbidden());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void give_byAReceptionistRevokedSinceSigningIn_is403() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", deskA.grantId());
        portal.give(deskA, atA, card, null).andExpect(status().isForbidden());
        assertThat(portal.accounts(portal.personOf(atA))).isZero();
    }

    @Test
    void give_forAnotherClinicsPatient_is404() throws Exception {
        portal.give(deskB, atA, card, null)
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
        portal.setupToken(deskA, atA, card, null);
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
        portal.setupToken(deskB, atB(), card, "NEW_SETUP_LINK");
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
        portal.setupToken(deskA, atA, card, null);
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
        String raw = portal.setupToken(deskA, atA, card, null);
        portal.give(deskA, atA, PatientFixtures.nationalId(1975), "NOT_A_CHOICE").andExpect(status().isBadRequest());
        assertThat(output.getAll()).doesNotContain(card).doesNotContain(raw);
    }
}
