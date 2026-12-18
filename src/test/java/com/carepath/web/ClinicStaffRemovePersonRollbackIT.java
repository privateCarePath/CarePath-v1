package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.domain.StaffType;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Disadvantage #5: when one of a person's roles changes between the read and the
 * write (another admin got there first), the whole removal rolls back: no role is
 * left removed on its own.
 */
@AutoConfigureMockMvc
class ClinicStaffRemovePersonRollbackIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private StaffRoleRepository staffRoles;

    @Test
    void removePerson_aRoleChangedMeanwhile_rollsBackEverything() throws Exception {
        StaffFixtures staff = new StaffFixtures(jdbc);
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        long doctor = staff.grant(nurse, StaffType.DOCTOR, "ACTIVE"); // the later grant: written last
        doReturn(0).when(staffRoles).revokeActive(eq(doctor), anyLong(), anyString());

        mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/remove", nurse.personId()).with(admin.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"left\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_ACTIVE"));

        assertThat(staff.status(nurse.grantId())).isEqualTo("ACTIVE");
        assertThat(staff.status(doctor)).isEqualTo("ACTIVE");
    }
}
