package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.security.Tokens;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * STF-R11: platform decisions on a facility. Each is one conditional UPDATE plus
 * one audit row in the same transaction. Allowed: PENDING -> VERIFIED | REJECTED,
 * VERIFIED -> SUSPENDED, SUSPENDED -> VERIFIED. Anything else, and the loser of a
 * race, is 409 FACILITY_STATE_CHANGED and writes nothing.
 */
@AutoConfigureMockMvc
class PlatformFacilityDecisionIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    private long adminId;

    @BeforeEach
    void seededAdmin() {
        adminId = PlatformFixtures.seededAdminId(jdbc);
    }

    @Test
    void verify_fromPending() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");

        decide(facility, "verify", PlatformFixtures.ALL_CHECKS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("VERIFIED"))
                .andExpect(jsonPath("$.verified_by").value(adminId));

        assertThat(jdbc.queryForObject("SELECT verified_at IS NOT NULL FROM facility WHERE id = ?", Boolean.class,
                facility)).isTrue();
        assertThat(audits(facility, "VERIFY")).isEqualTo(1);
    }

    @Test
    void verify_fromSuspended_reinstates() throws Exception {
        long facility = PlatformFixtures.facility(jdbc, "SUSPENDED");
        decide(facility, "verify", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("VERIFIED"));
    }

    // ------------------------------------------------------------------ the three checks (#3)

    @Test
    void verify_fromPending_withoutChecks_is400() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        decide(facility, "verify", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CHECKS_REQUIRED"));
        decide(facility, "verify", "{\"checks\":[\"LICENCE\",\"PHONE\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CHECKS_REQUIRED"));
        assertThat(statusOf(facility)).isEqualTo("PENDING");
        assertThat(audits(facility, "VERIFY")).isZero();
    }

    @Test
    void verify_fromPending_recordsTheChecks() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        decide(facility, "verify", "{\"checks\":[\"ADDRESS\",\"LICENCE\",\"PHONE\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("VERIFIED"));
        assertThat(jdbc.queryForObject("SELECT reason FROM platform_admin_audit_log WHERE facility_id = ? "
                + "AND action = 'VERIFY'", String.class, facility)).isEqualTo("checks:LICENCE,PHONE,ADDRESS");
    }

    @Test
    void verify_repeatedOrUnknownChecks_is400() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        decide(facility, "verify", "{\"checks\":[\"LICENCE\",\"LICENCE\",\"PHONE\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CHECKS_REQUIRED"));
        decide(facility, "verify", "{\"checks\":[\"FOO\"]}").andExpect(status().isBadRequest());
        assertThat(statusOf(facility)).isEqualTo("PENDING");
        assertThat(audits(facility, "VERIFY")).isZero();
    }

    @Test
    void verify_pendingWithoutLicenceOrPhone_is422() throws Exception {
        long noLicence = PlatformFixtures.completeFacility(jdbc, "PENDING");
        jdbc.update("UPDATE facility SET license_number = NULL WHERE id = ?", noLicence);
        long noPhone = PlatformFixtures.completeFacility(jdbc, "PENDING");
        jdbc.update("UPDATE facility SET phone = NULL WHERE id = ?", noPhone);

        for (long facility : new long[] {noLicence, noPhone}) {
            decide(facility, "verify", PlatformFixtures.ALL_CHECKS)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("FACILITY_DETAILS_INCOMPLETE"));
            assertThat(statusOf(facility)).isEqualTo("PENDING");
        }
    }

    @Test
    void verify_fromSuspended_needsNoChecks() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andExpect(status().isOk());
        decide(facility, "suspend", "{\"reason\":\"complaint\"}").andExpect(status().isOk());

        decide(facility, "verify", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("VERIFIED"));
        assertThat(jdbc.queryForList("SELECT reason FROM platform_admin_audit_log WHERE facility_id = ? "
                + "AND action = 'VERIFY' ORDER BY id", String.class, facility))
                .containsExactly("checks:LICENCE,PHONE,ADDRESS", null);
    }

    @Test
    void reject_requiresReason() throws Exception {
        long facility = PlatformFixtures.facility(jdbc, "PENDING");

        decide(facility, "reject", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        decide(facility, "reject", "{\"reason\":\"   \"}").andExpect(status().isBadRequest());
        assertThat(audits(facility, "REJECT")).isZero();

        decide(facility, "reject", "{\"reason\":\"License could not be confirmed\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("REJECTED"))
                .andExpect(jsonPath("$.rejection_reason").value("License could not be confirmed"));
        assertThat(jdbc.queryForObject("SELECT reason FROM platform_admin_audit_log WHERE facility_id = ? "
                + "AND action = 'REJECT'", String.class, facility)).isEqualTo("License could not be confirmed");
    }

    @Test
    void suspend_onlyFromVerified() throws Exception {
        long pending = PlatformFixtures.facility(jdbc, "PENDING");
        decide(pending, "suspend", "{\"reason\":\"complaint\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FACILITY_STATE_CHANGED"));
        assertThat(audits(pending, "SUSPEND")).isZero();

        long verified = PlatformFixtures.facility(jdbc, "VERIFIED");
        decide(verified, "suspend", "{\"reason\":\"complaint\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verification_status").value("SUSPENDED"));
        assertThat(audits(verified, "SUSPEND")).isEqualTo(1);
    }

    @Test
    void decision_isAuditedOnce() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andExpect(status().isOk());
        decide(facility, "verify", PlatformFixtures.ALL_CHECKS)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FACILITY_STATE_CHANGED"));
        decide(facility, "reject", "{\"reason\":\"too late\"}").andExpect(status().isConflict());

        assertThat(audits(facility, "VERIFY")).isEqualTo(1);
        assertThat(audits(facility, "REJECT")).isZero();
        assertThat(jdbc.queryForObject("SELECT verification_status FROM facility WHERE id = ?", String.class, facility))
                .isEqualTo("VERIFIED");
    }

    @Test
    void unknownFacility_is404() throws Exception {
        decide(Long.MAX_VALUE, "verify", null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_FOUND"));
    }

    /** Review focus 2: two platform admins deciding at once. One decision, one audit row. */
    @Test
    void concurrentDecisions_oneWins() throws Exception {
        for (int round = 0; round < 20; round++) {
            long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Future<Integer>> outcomes = new ArrayList<>();
            try {
                outcomes.add(pool.submit(() -> {
                    start.await();
                    return decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andReturn().getResponse().getStatus();
                }));
                outcomes.add(pool.submit(() -> {
                    start.await();
                    return decide(facility, "reject", "{\"reason\":\"duplicate\"}").andReturn().getResponse().getStatus();
                }));
                start.countDown();
                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> outcome : outcomes) {
                    statuses.add(outcome.get(30, TimeUnit.SECONDS));
                }
                assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(200, 409);
            } finally {
                pool.shutdownNow();
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log WHERE facility_id = ?",
                    Integer.class, facility)).as("round " + round).isEqualTo(1);
        }
    }

    @Test
    void verify_extendsOpenInvites_evenExpiredOnes() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        String raw = openInvite(facility, "now() - interval '1 day'");

        decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andExpect(status().isOk());

        assertThat(hoursLeft(raw)).isBetween(71.0, 72.1);
        mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + raw + "\",\"password\":\"Pending-Clinic-Pass-1\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void verify_keepsALaterExpiry() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        String raw = openInvite(facility, "now() + interval '100 hours'");
        decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andExpect(status().isOk());
        assertThat(hoursLeft(raw)).isGreaterThan(99.0);
    }

    @Test
    void reinstate_doesNotExtendInvites() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "SUSPENDED");
        String raw = openInvite(facility, "now() + interval '1 hour'");
        decide(facility, "verify", null).andExpect(status().isOk());
        assertThat(hoursLeft(raw)).isLessThan(1.1);
    }

    @Test
    void usedAndSupersededInvites_areNotExtended() throws Exception {
        long facility = PlatformFixtures.completeFacility(jdbc, "PENDING");
        String used = openInvite(facility, "now() - interval '1 day'");
        String superseded = openInvite(facility, "now() - interval '1 day'");
        jdbc.update("UPDATE invite_token SET used_at = now() WHERE token_hash = ?", Tokens.sha256Hex(used));
        jdbc.update("UPDATE invite_token SET superseded_at = now() WHERE token_hash = ?", Tokens.sha256Hex(superseded));

        decide(facility, "verify", PlatformFixtures.ALL_CHECKS).andExpect(status().isOk());

        assertThat(hoursLeft(used)).isNegative();
        assertThat(hoursLeft(superseded)).isNegative();
    }

    /** A pending NURSE's open invite in {@code facility}, expiring at {@code expiresAt} (SQL); returns the raw token. */
    private String openInvite(long facility, String expiresAt) {
        StaffFixtures.Member nurse = new StaffFixtures(jdbc).pending(facility, StaffType.NURSE);
        String raw = "raw-" + UUID.randomUUID();
        jdbc.update("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at) VALUES (?, ?, ?, "
                + expiresAt + ")", facility, nurse.userId(), Tokens.sha256Hex(raw));
        return raw;
    }

    private double hoursLeft(String raw) {
        return jdbc.queryForObject("SELECT extract(epoch FROM expires_at - now()) / 3600 FROM invite_token "
                + "WHERE token_hash = ?", Double.class, Tokens.sha256Hex(raw));
    }

    private ResultActions decide(long facility, String decision, String body) throws Exception {
        var request = post("/api/v1/platform/facilities/{id}/" + decision, facility).with(platformAdmin(adminId));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
    }

    private String statusOf(long facility) {
        return jdbc.queryForObject("SELECT verification_status FROM facility WHERE id = ?", String.class, facility);
    }

    private int audits(long facility, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM platform_admin_audit_log WHERE facility_id = ? AND action = ?",
                Integer.class, facility, action);
    }
}
