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
 * Disadvantage #5: two admins, each also a doctor, remove each other at the same
 * moment. One removal wins, the other is LAST_ADMIN, and nobody is left half
 * removed: the survivor keeps both roles, the removed one has none.
 */
@AutoConfigureMockMvc
class ClinicStaffRemovePersonConcurrencyIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void twoAdminsRemovingEachOther_leaveOneWhole() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        for (int round = 0; round < 20; round++) {
            long clinic = staff.verifiedClinic();
            Member first = staff.active(clinic, StaffType.ADMIN);
            staff.grant(first, StaffType.DOCTOR, "ACTIVE");
            Member second = staff.active(clinic, StaffType.ADMIN);
            staff.grant(second, StaffType.DOCTOR, "ACTIVE");

            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Integer> statuses = new ArrayList<>();
            try {
                List<Future<Integer>> calls = List.of(
                        pool.submit(() -> remove(start, first, second)),
                        pool.submit(() -> remove(start, second, first)));
                start.countDown();
                for (Future<Integer> call : calls) {
                    statuses.add(call.get(30, TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(204, 409);
            List<Integer> activeRoles = List.of(activeRoles(first), activeRoles(second));
            assertThat(activeRoles).as("round " + round).containsExactlyInAnyOrder(0, 2);
        }
    }

    private int activeRoles(Member member) {
        return jdbc.queryForObject("SELECT count(*) FROM staff_role WHERE person_id = ? AND clinic_id = ? "
                + "AND status = 'ACTIVE'", Integer.class, member.personId(), member.facilityId());
    }

    private int remove(CountDownLatch start, Member caller, Member target) throws Exception {
        start.await();
        return mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/remove", target.personId())
                        .with(caller.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"race\"}"))
                .andReturn().getResponse().getStatus();
    }
}
