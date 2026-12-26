package com.carepath.cache;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Map;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The lookup cache's Redis is unreachable: lookups are served from the database. */
@AutoConfigureMockMvc
class PatientLookupCacheUnavailableIT extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @MockitoBean
    StringRedisTemplate redis;

    @Test
    void redisDown_lookupStillWorks() throws Exception {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        String nationalId = PatientFixtures.nationalId(LocalDate.of(1980, 2, 2), "01", true);
        Map<String, Object> body = PatientFixtures.byNationalId(nationalId, "Mona Ali", "01001234567");
        String created = mockMvc.perform(post("/api/v1/patients").with(desk.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(created).path("id").asLong();

        mockMvc.perform(post("/api/v1/patients/lookup").with(desk.auth()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("national_id", nationalId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }
}
