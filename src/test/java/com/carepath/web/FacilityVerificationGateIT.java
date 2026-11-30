package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static com.carepath.support.TestAuthentication.staff;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The facility verification gate (TEN-R6, TEN-R9), ported from legacy.
 *
 * <p>Every authenticated staff request re-reads its facility's
 * {@code verification_status} by primary key, with no cache, so a facility
 * suspended after the caller authenticated is refused on the very next request.
 * A staff endpoint is any route on the staff chain; the A0 error probe's
 * {@code /typed} route (ADMIN) stands in until A1's own routes exist.
 *
 * <p>Legacy cases that need login, registration or the platform endpoints are
 * ported elsewhere (see the A1 commit body).
 */
@AutoConfigureMockMvc
class FacilityVerificationGateIT extends IntegrationTest {

    private static final String STAFF_ROUTE = "/api/v1/error-probe/typed";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aVerifiedFacility_passesTheGate() throws Exception {
        long facility = facility("VERIFIED");
        call(facility).andExpect(status().isOk());
    }

    @Test
    void aPendingFacility_is403FacilityNotVerified() throws Exception {
        refused(call(facility("PENDING")));
    }

    @Test
    void aRejectedFacility_is403FacilityNotVerified() throws Exception {
        long facility = jdbc.queryForObject("INSERT INTO facility (type, name, verification_status, rejection_reason) "
                + "VALUES ('CLINIC', 'Gate', 'REJECTED', 'licence not confirmed') RETURNING id", Long.class);
        refused(call(facility));
    }

    @Test
    void aSuspendedFacility_is403FacilityNotVerified() throws Exception {
        refused(call(facility("SUSPENDED")));
    }

    @Test
    void anUnknownFacility_is403FacilityNotVerified() throws Exception {
        refused(call(Long.MAX_VALUE));
    }

    /** Review focus 3: no cache between the platform's decision and the next request. */
    @Test
    void aFacilitySuspendedAfterAuthentication_isRefusedOnTheNextRequest() throws Exception {
        long facility = facility("VERIFIED");
        call(facility).andExpect(status().isOk());

        jdbc.update("UPDATE facility SET verification_status = 'SUSPENDED' WHERE id = ?", facility);
        refused(call(facility));

        jdbc.update("UPDATE facility SET verification_status = 'VERIFIED' WHERE id = ?", facility);
        call(facility).andExpect(status().isOk());
    }

    @Test
    void theRefusalCarriesTheSecurityHeaders() throws Exception {
        call(facility("PENDING"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().exists("Cache-Control"));
    }

    @Test
    void anonymousRequests_areNotChecked() throws Exception {
        mockMvc.perform(get("/api/v1/health")).andExpect(status().isOk());
    }

    @Test
    void platformRequests_bindNoFacility_soTheGateDoesNotApply() throws Exception {
        // No platform route exists before Task 6; reaching the dispatcher (404) rather
        // than FACILITY_NOT_VERIFIED shows the gate stayed out of the platform realm.
        mockMvc.perform(get("/api/v1/platform/no-such-route").with(platformAdmin(1L)))
                .andExpect(status().isNotFound());
    }

    private long facility(String status) {
        return jdbc.queryForObject("INSERT INTO facility (type, name, verification_status) VALUES ('CLINIC', 'Gate', ?) "
                + "RETURNING id", Long.class, status);
    }

    private ResultActions call(long facilityId) throws Exception {
        return mockMvc.perform(get(STAFF_ROUTE).param("count", "1").with(staff(1L, 1L, facilityId, StaffType.ADMIN)));
    }

    private static void refused(ResultActions actions) throws Exception {
        actions.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FACILITY_NOT_VERIFIED"));
    }
}
