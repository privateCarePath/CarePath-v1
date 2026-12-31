package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.carepath.domain.StaffType;
import com.carepath.support.StaffFixtures.Member;

import tools.jackson.databind.JsonNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Every way a share ends, each one alone, and that nothing brings it back (SHR-9, SHR-10). */
class RecordShareEndsIT extends SharingIntegrationTest {

    private long share;

    @BeforeEach
    void aShareThatWorks() throws Exception {
        visits.record(amal.auth(), atAmal, "Asthma");
        share = sharedByBoth();
        assertThat(record().path("clinics").size()).isEqualTo(2);
    }

    @Test
    void thePatientStopsIt_andTheNextRequestIs404() throws Exception {
        assertThat(stop(account, share)).isEqualTo(204);
        assertClosed();
        assertThat(stop(account, share)).as("again").isEqualTo(204);
        assertThat(ends()).containsExactly("STOPPED");
    }

    @Test
    void nobodyElseCanStopIt() throws Exception {
        long stranger = strangersAccount();
        assertThat(shares.refused(shares.stop(stranger, share), 404)).isEqualTo("RECORD_SHARE_NOT_FOUND");
        assertThat(shares.refused(shares.stop(stranger, 999_999_999L), 404)).isEqualTo("RECORD_SHARE_NOT_FOUND");
        assertThat(ends()).isEmpty();
        record();
    }

    @Test
    void theTimeIsOver() throws Exception {
        shares.endsAt(share, "now()");
        assertClosed();
        assertThat(stop(account, share)).isEqualTo(204);
        assertThat(ends()).as("it had ended by itself").isEmpty();
    }

    @Test
    void theLicenceIsWithdrawn_andVerifyingAgainDoesntReviveIt() throws Exception {
        jdbc.update("UPDATE doctor_licence SET state = 'WITHDRAWN', reason = 'lapsed' WHERE app_user_id = ?", omar.userId());
        assertClosed();
        staff.licence(omar, "VERIFIED", "NEW" + omar.userId());
        assertClosed();
    }

    @Test
    void theDoctorsRoleEnds_andAnotherRoleDoesntReviveIt() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", omar.grantId());
        assertClosed();
        staff.grant(omar, StaffType.DOCTOR, "ACTIVE");
        assertClosed();
    }

    /** The doors before this one answer already; the share is closed behind them too. */
    @Test
    void theLoginIsClosed_orTheClinicSuspended() throws Exception {
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", omar.userId());
        assertRefused();
        jdbc.update("UPDATE app_user SET active = true WHERE id = ?", omar.userId());
        record();
        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", omar.facilityId());
        assertRefused();
        assertThat(jdbc.queryForObject("SELECT count(*) " + com.carepath.share.OpenShare.STANDING + " AND s.id = ?",
                Integer.class, share)).isZero();
    }

    @Test
    void aNewPasswordFromASetupLink() throws Exception {
        assertThat(setsUpAgain(amal, atAmal).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertClosed();
    }

    /** An administrator can sign in as the doctor with a link they make. The patient agreed to the doctor (SHR-10). */
    @Test
    void theDoctorGetsANewPassword() throws Exception {
        String code = shares.code(omar, atNile);
        Member admin = staff.active(omar.facilityId(), StaffType.ADMIN);
        String link = shares.json(mockMvc.perform(MockMvcRequestBuilders
                .post("/api/v1/clinic/staff/people/{id}/password-link", omar.personId()).with(admin.auth())), 201)
                .path("invite_url").asString();
        assertThat(mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/accept-invite")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(java.util.Map.of(
                        "token", link.substring(link.indexOf("token=") + 6), "password", "another-Passw0rd"))))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(shares.refused(shares.agree(account, code, List.of(amal.facilityId())), 400))
                .as("a code from before it").isEqualTo("RECORD_SHARE_REQUEST_INVALID");
        assertNotShared();
        assertThat(shares.json(shares.list(account), 200).get(0).path("ended").asString()).isEqualTo("CLOSED");
    }

    @Test
    void theOtherClinicRemovesTheLink_itsVisitsGo_theRestStays_andLinkingAgainDoesntBringThemBack() throws Exception {
        unlink(amal, atAmal);
        assertOnlyBadr();
        portal.link(account, atAmal, amal);
        assertOnlyBadr();
        unlink(badr, atBadr);
        assertThat(record().path("clinics").size()).isZero();
    }

    private void assertOnlyBadr() throws Exception {
        JsonNode record = record();
        assertThat(texts(record.path("clinics"), "clinic")).containsExactly("Badr Clinic");
        assertThat(record.toString()).doesNotContain("Asthma", "Amal");
    }

    private void assertClosed() throws Exception {
        int before = shares.openings(atNile);
        assertNotShared();
        assertThat(shares.json(shares.state(omar, atNile), 200).path("state").asString()).isEqualTo("NONE");
        assertThat(shares.openings(atNile)).as("a refused reading is no opening").isEqualTo(before);
    }

    private void assertRefused() throws Exception {
        assertThat(shares.read(omar, atNile).andReturn().getResponse().getStatus()).isIn(401, 403, 404);
    }

    private int stop(long by, long id) throws Exception {
        return shares.stop(by, id).andReturn().getResponse().getStatus();
    }

    private List<String> ends() {
        return jdbc.queryForList("SELECT reason FROM record_share_end WHERE share_id = ?", String.class, share);
    }
}
