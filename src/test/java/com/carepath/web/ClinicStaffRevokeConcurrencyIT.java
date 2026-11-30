package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Review focus 1 (STF-R5): two admins revoking each other at the same moment must
 * leave one ACTIVE admin, not zero. Revokes in one facility serialise on the
 * facility row lock, so the second sees the first's commit and is refused.
 */
@AutoConfigureMockMvc
class ClinicStaffRevokeConcurrencyIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void twoAdminsRevokingEachOther_leaveOneActive() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        for (int round = 0; round < 20; round++) {
            long clinic = staff.verifiedClinic();
            Member first = staff.active(clinic, StaffType.ADMIN);
            Member second = staff.active(clinic, StaffType.ADMIN);

            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Integer> statuses = new ArrayList<>();
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> revoke(start, first, second)),
                        pool.submit(() -> revoke(start, second, first)));
                start.countDown();
                for (Future<Integer> call : calls) {
                    statuses.add(call.get(30, TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(staff.activeAdmins(clinic)).as("round " + round).isEqualTo(1);
            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(204, 409);
        }
    }

    private int revoke(CountDownLatch start, Member caller, Member target) throws Exception {
        start.await();
        return mockMvc.perform(post("/api/v1/clinic/staff/{id}/revoke", target.grantId()).with(caller.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"race\"}"))
                .andReturn().getResponse().getStatus();
    }
}
