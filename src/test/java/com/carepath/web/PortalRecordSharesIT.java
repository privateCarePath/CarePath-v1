package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.carepath.support.StaffFixtures.Member;

import tools.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;

/** "Who can see my record" (SHR-9, SHR-11). */
class PortalRecordSharesIT extends SharingIntegrationTest {

    @Test
    void nothingYet() throws Exception {
        assertThat(list().size()).isZero();
    }

    /** Nile Clinic isn't linked to the account, so the patient's access log can't show this. */
    @Test
    void thePatientSeesWhoOpenedIt_andWhen_alsoFromAClinicThatIsntLinked() throws Exception {
        sharedByBoth();
        record();
        record();
        var answer = shares.list(account);
        assertThat(answer.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode share = shares.json(answer, 200).get(0);
        assertThat(share.path("doctor_name").asString()).isEqualTo("Dr Omar");
        assertThat(share.path("doctor_specialty").asString()).isEqualTo("General Practice");
        assertThat(share.path("clinic").asString()).isEqualTo("Nile Clinic");
        assertThat(share.path("clinics").valueStream().map(JsonNode::asString)).containsExactly("Amal Clinic", "Badr Clinic");
        assertThat(share.path("open").asBoolean()).isTrue();
        assertThat(share.has("ended")).isFalse();
        assertThat(share.path("agreed_at").asString()).isNotBlank();
        assertThat(share.path("until").asString()).isNotBlank();
        assertThat(share.path("openings").path("total").asInt()).isEqualTo(2);
        assertThat(share.path("openings").path("times").size()).isEqualTo(2);
        assertThat(share.path("openings").path("times").get(0).asString())
                .isGreaterThanOrEqualTo(share.path("openings").path("times").get(1).asString());
    }

    @Test
    void onlyTheNewestTwentyOpeningsAreListed_andAllAreCounted() throws Exception {
        sharedByBoth();
        record();
        jdbc.update("INSERT INTO access_log (facility_id, actor_type, user_id, actor_staff_types, patient_id, person_id, "
                + "action) SELECT facility_id, actor_type, user_id, actor_staff_types, patient_id, person_id, action "
                + "FROM access_log, generate_series(1, 24) WHERE patient_id = ? AND action = 'VIEW_SHARED_RECORD'", atNile);
        JsonNode openings = list().get(0).path("openings");
        assertThat(openings.path("total").asInt()).isEqualTo(25);
        assertThat(openings.path("times").size()).isEqualTo(20);
    }

    @Test
    void openOnesComeFirst_thenTheEndedOnes_eachWithWhy() throws Exception {
        Member ziad = doctor("Zahra Clinic", "Dr Ziad");
        long atZahra = patients.register(ziad.auth(), nationalId, "Mona Ali", "01001234567");
        Member dina = doctor("Delta Clinic", "Dr Dina");
        long atDelta = patients.register(dina.auth(), nationalId, "Mona Ali", "01001234567");
        long replaced = sharedByBoth();
        record();
        long open = sharedByBoth();
        long stopped = shares.shared(ziad, atZahra, account, List.of(amal.facilityId()));
        shares.stop(account, stopped);
        long expired = shares.shared(ziad, atZahra, account, List.of(amal.facilityId()));
        shares.endsAt(expired, "now()");
        long closed = shares.shared(dina, atDelta, account, List.of(amal.facilityId()));
        jdbc.update("UPDATE doctor_licence SET state = 'WITHDRAWN', reason = 'lapsed' WHERE app_user_id = ?", dina.userId());

        JsonNode list = list();
        assertThat(list.valueStream().map(s -> s.path("id").asLong())).containsExactly(open, closed, expired, stopped, replaced);
        assertThat(list.valueStream().map(s -> s.path("open").asBoolean())).containsExactly(true, false, false, false, false);
        assertThat(texts(list, "ended")).containsExactly("", "CLOSED", "EXPIRED", "STOPPED", "REPLACED");
        assertThat(list.valueStream().map(s -> s.has("ended_at"))).containsExactly(false, false, true, true, true);
        assertThat(list.valueStream().map(s -> s.path("openings").path("total").asInt()))
                .as("each opening under the share it was made with").containsExactly(0, 0, 0, 0, 1);
        assertThat(list.get(0).path("openings").has("times")).isTrue();
    }

    /** A reading that began a moment before the patient pressed Stop is still theirs to see (Review Focus 2). */
    @Test
    void anOpeningThatFinishedAfterStop_stillShows() throws Exception {
        long share = sharedByBoth();
        shares.stop(account, share);
        jdbc.update("INSERT INTO access_log (facility_id, actor_type, user_id, actor_staff_types, patient_id, person_id, "
                + "action) VALUES (?, 'STAFF', ?, 'DOCTOR', ?, ?, 'VIEW_SHARED_RECORD')", omar.facilityId(), omar.userId(),
                atNile, portal.personOf(atNile));
        assertThat(list().get(0).path("openings").path("total").asInt()).isEqualTo(1);
        assertNotShared();
    }

    /** An open share says what can be read now, and an ended one what was agreed to. */
    @Test
    void aClinicThatRemovedAccess_leavesAnOpenShare() throws Exception {
        long share = sharedByBoth();
        unlink(badr, atBadr);
        assertThat(list().get(0).path("clinics").valueStream().map(JsonNode::asString)).containsExactly("Amal Clinic");
        shares.stop(account, share);
        assertThat(list().get(0).path("clinics").valueStream().map(JsonNode::asString))
                .containsExactly("Amal Clinic", "Badr Clinic");
    }

    @Test
    void someoneElsesNeverShow() throws Exception {
        sharedByBoth();
        record();
        long stranger = strangersAccount();
        assertThat(shares.json(shares.list(stranger), 200).size()).isZero();
    }

    /**
     * Whoever a clinic hands a setup link to sees that clinic only (POR-5), so not from which others, and with which
     * doctors, the account shared before.
     */
    @Test
    void afterANewSetup_nothingFromBeforeShows() throws Exception {
        long share = sharedByBoth();
        record();
        Member zahra = doctor("Zahra Clinic", "Dr Ziad");
        long atZahra = patients.register(zahra.auth(), nationalId, "Mona Ali", "01001234567");
        assertThat(setsUpAgain(zahra, atZahra).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(list().size()).isZero();
        assertThat(shares.refused(shares.stop(account, share), 404)).isEqualTo("RECORD_SHARE_NOT_FOUND");
    }

    /** Once Nile Clinic is linked, its lines are in the patient's log as well, in words of their own. */
    @Test
    void thePatientsAccessLogNamesIt() throws Exception {
        portal.link(account, atNile, omar);
        sharedByBoth();
        record();
        var response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/portal/access-log").header("Authorization", shares.bearer(account))).andReturn().getResponse();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("\"SHARED_RECORD\"");
    }

    private JsonNode list() throws Exception {
        return shares.json(shares.list(account), 200);
    }
}
