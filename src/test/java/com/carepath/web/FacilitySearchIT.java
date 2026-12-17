package com.carepath.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.carepath.support.IntegrationTest;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** The public facility search the login form uses (§1.1): VERIFIED facilities only, safe fields only. */
@AutoConfigureMockMvc
class FacilitySearchIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void isPublic_andFindsVerifiedFacilitiesByName() throws Exception {
        String name = "Nile-" + UUID.randomUUID();
        long id = facility(name, "VERIFIED");

        mockMvc.perform(post("/api/v1/facilities/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name.toLowerCase() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].name").value(name));
    }

    @Test
    void search_listsPendingClinics_withTheirStatus() throws Exception {
        String stem = "Waiting-" + UUID.randomUUID();
        long pending = facility(stem + "-a-pending", "PENDING");
        long verified = facility(stem + "-b-verified", "VERIFIED");

        mockMvc.perform(post("/api/v1/facilities/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + stem + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(pending))
                .andExpect(jsonPath("$[0].verification_status").value("PENDING"))
                .andExpect(jsonPath("$[1].id").value(verified))
                .andExpect(jsonPath("$[1].verification_status").value("VERIFIED"));
    }

    @Test
    void search_neverListsRejectedOrSuspended() throws Exception {
        String stem = "Hidden-" + UUID.randomUUID();
        facility(stem + "-rejected", "REJECTED");
        facility(stem + "-suspended", "SUSPENDED");
        long verified = facility(stem + "-verified", "VERIFIED");

        mockMvc.perform(post("/api/v1/facilities/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + stem + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(verified));
    }

    @Test
    void noSensitiveFields() throws Exception {
        String name = "Safe-" + UUID.randomUUID();
        facility(name, "VERIFIED");

        mockMvc.perform(post("/api/v1/facilities/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].*", Matchers.hasSize(5)))
                .andExpect(jsonPath("$[0].verification_status").value("VERIFIED"))
                .andExpect(jsonPath("$[0].license_number").doesNotExist())
                .andExpect(jsonPath("$[0].phone").doesNotExist());
    }

    @Test
    void anOutOfRangeLatitude_is400() throws Exception {
        mockMvc.perform(post("/api/v1/facilities/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":120,\"lng\":30}"))
                .andExpect(status().isBadRequest());
    }

    private long facility(String name, String status) {
        return jdbc.queryForObject("INSERT INTO facility (type, name, address, phone, license_number, verification_status, "
                + "rejection_reason) VALUES ('CLINIC', ?, '1 Corniche', '0100', ?, ?, ?) RETURNING id", Long.class,
                name, "LIC-" + UUID.randomUUID(), status, "REJECTED".equals(status) ? "x" : null);
    }
}
