package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static com.carepath.support.TestAuthentication.staff;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The platform facility list, and who may reach the platform realm at all. */
@AutoConfigureMockMvc
class PlatformFacilityIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void list_returnsFacilities_filteredByStatus() throws Exception {
        PlatformFixtures.clearFacilities(jdbc);
        long admin = PlatformFixtures.seededAdminId(jdbc);
        long pending = PlatformFixtures.facility(jdbc, "PENDING");
        long verified = PlatformFixtures.facility(jdbc, "VERIFIED");

        mockMvc.perform(get("/api/v1/platform/facilities").with(platformAdmin(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + pending + ")]").exists())
                .andExpect(jsonPath("$[?(@.id == " + verified + ")]").exists());
        mockMvc.perform(get("/api/v1/platform/facilities").param("status", "PENDING").with(platformAdmin(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + pending + ")]").exists())
                .andExpect(jsonPath("$[?(@.id == " + verified + ")]").doesNotExist())
                .andExpect(jsonPath("$[*].verification_status").value(
                        org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("PENDING"))));
    }

    /** Ported from legacy FacilityVerificationGateIT.aStaffJwt_is403OnEveryPlatformEndpoint. */
    @Test
    void nonPlatformCaller_is403() throws Exception {
        long facility = PlatformFixtures.facility(jdbc, "VERIFIED");
        var staffAdmin = staff(1L, 1L, facility, StaffType.ADMIN, StaffType.DOCTOR);
        for (MockHttpServletRequestBuilder request : platformRequests(facility)) {
            mockMvc.perform(request.with(staffAdmin)).andExpect(status().isForbidden());
        }
    }

    @Test
    void anonymousCaller_is401() throws Exception {
        long facility = PlatformFixtures.facility(jdbc, "PENDING");
        for (MockHttpServletRequestBuilder request : platformRequests(facility)) {
            mockMvc.perform(request).andExpect(status().isUnauthorized());
        }
    }

    private static MockHttpServletRequestBuilder[] platformRequests(long facility) {
        return new MockHttpServletRequestBuilder[] {
                get("/api/v1/platform/facilities"),
                post("/api/v1/platform/facilities").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"CLINIC\",\"name\":\"X\",\"first_admin\":"
                                + "{\"full_name\":\"A\",\"email\":\"a@b.test\"}}"),
                post("/api/v1/platform/facilities/{id}/verify", facility),
                post("/api/v1/platform/facilities/{id}/reject", facility)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"),
                post("/api/v1/platform/facilities/{id}/suspend", facility)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"),
                get("/api/v1/platform/facilities/{id}", facility),
                post("/api/v1/platform/facilities/{id}/first-admin/invite", facility),
        };
    }
}
