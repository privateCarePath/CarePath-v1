package com.carepath.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.security.JwtService;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class SessionStateCacheIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private SessionStateCache sessionStates;

    @Test
    void theCheckIsCached_withAShortTtl_andHoldsNoTokenOrPersonalData() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        Member nurse = staff.active(staff.verifiedClinic(), StaffType.NURSE);
        String token = jwtService.issueStaff(nurse.userId(), nurse.facilityId(), nurse.personId(), Set.of(StaffType.NURSE), 0);

        mockMvc.perform(get("/api/v1/users/{id}", nurse.userId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        String key = SessionStateCache.staffKey(nurse.userId());
        assertThat(redis.opsForValue().get(key)).isEqualTo("ACTIVE:0:NURSE");
        Long ttl = redis.getExpire(key);
        assertThat(Duration.ofSeconds(ttl)).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aFillComputedBeforeAnEviction_isDiscarded() {
        String key = SessionStateCache.staffKey(System.nanoTime());
        SessionStateCache.Lookup lookup = sessionStates.lookup(key);
        assertThat(lookup.state()).isEmpty();

        sessionStates.evict(key);
        sessionStates.putIfCurrent(key, "ACTIVE:0:ADMIN,DOCTOR", lookup.generation());
        assertThat(redis.hasKey(key)).isFalse();

        SessionStateCache.Lookup fresh = sessionStates.lookup(key);
        sessionStates.putIfCurrent(key, "ACTIVE:0:ADMIN", fresh.generation());
        assertThat(redis.opsForValue().get(key)).isEqualTo("ACTIVE:0:ADMIN");
    }
}
