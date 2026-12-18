package com.carepath.web;

import static com.carepath.support.TestAuthentication.platformAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carepath.domain.Person;
import com.carepath.domain.StaffType;
import com.carepath.service.EmailNotifier;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The clinic staff roster, pending invites and revoke (STF-R3, R5, R7, R10, R25),
 * the in-scope cases of legacy {@code StaffJoinFlowIT}. Approve and reject are not
 * ported (D11).
 */
@AutoConfigureMockMvc
class ClinicStaffIT extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private EmailNotifier emailNotifier;

    private StaffFixtures staff;

    @BeforeEach
    void fixtures() {
        staff = new StaffFixtures(jdbc);
    }

    @AfterEach
    void resetSpy() {
        reset(emailNotifier);
    }

    @Test
    void roster_onlyOwnFacility() throws Exception {
        long clinic = staff.verifiedClinic();
        long other = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member invited = staff.pending(clinic, StaffType.NURSE);
        Member elsewhere = staff.active(other, StaffType.ADMIN);

        mockMvc.perform(get("/api/v1/clinic/staff").with(admin.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].staff_role_id").value(org.hamcrest.Matchers.containsInAnyOrder(
                        (int) admin.grantId(), (int) doctor.grantId())))
                .andExpect(jsonPath("$[?(@.staff_role_id == " + invited.grantId() + ")]").doesNotExist())
                .andExpect(jsonPath("$[?(@.staff_role_id == " + elsewhere.grantId() + ")]").doesNotExist());
    }

    /** STF-R10 and D11: the pending list is this clinic's unaccepted invites, never another clinic's. */
    @Test
    void pending_listsUnacceptedInvites() throws Exception {
        long clinic = staff.verifiedClinic();
        long other = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member invited = staff.pending(clinic, StaffType.DOCTOR);
        Member elsewhere = staff.pending(other, StaffType.NURSE);

        mockMvc.perform(get("/api/v1/clinic/staff/pending").with(admin.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].staff_role_id").value(invited.grantId()))
                .andExpect(jsonPath("$[0].staff_type").value("DOCTOR"))
                .andExpect(jsonPath("$[?(@.staff_role_id == " + elsewhere.grantId() + ")]").doesNotExist());
    }

    @Test
    void revoke_activeToRejected_withReason() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);

        revoke(admin.auth(), nurse.grantId(), "Left the clinic").andExpect(status().isNoContent());

        assertThat(staff.status(nurse.grantId())).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT rejected_reason FROM staff_role WHERE id = ?", String.class,
                nurse.grantId())).isEqualTo("Left the clinic");
        verify(emailNotifier).notifyStaffRoleRejected(any(Person.class), eq(clinic), eq("Left the clinic"));
    }

    /** STF-R7: a failed email never undoes a committed revoke. */
    @Test
    void revoke_survivesAFailingEmail() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        doThrow(new IllegalStateException("SMTP unavailable"))
                .when(emailNotifier).notifyStaffRoleRejected(any(), anyLong(), any());

        revoke(admin.auth(), nurse.grantId(), "Left the clinic").andExpect(status().isNoContent());

        assertThat(staff.status(nurse.grantId())).isEqualTo("REJECTED");
    }

    @Test
    void revoke_requiresAReason() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);

        mockMvc.perform(post("/api/v1/clinic/staff/{id}/revoke", nurse.grantId()).with(admin.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(staff.status(nurse.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void revoke_lastAdmin_is409() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);

        revoke(admin.auth(), admin.grantId(), "stepping down")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        assertThat(staff.status(admin.grantId())).isEqualTo("ACTIVE");
        verify(emailNotifier, never()).notifyStaffRoleRejected(any(), anyLong(), any());
    }

    /** R10: an admin grant whose credential is inactive does not count as a remaining admin. */
    @Test
    void revoke_lastAdmin_ignoresAnInactiveAdminCredential() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        staff.member(clinic, StaffType.ADMIN, "ACTIVE", false);

        revoke(admin.auth(), admin.grantId(), "stepping down")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));
    }

    @Test
    void revoke_anAdmin_whenAnotherActiveAdminRemains() throws Exception {
        long clinic = staff.verifiedClinic();
        Member first = staff.active(clinic, StaffType.ADMIN);
        Member second = staff.active(clinic, StaffType.ADMIN);

        revoke(first.auth(), second.grantId(), "duplicate account").andExpect(status().isNoContent());
        assertThat(staff.activeAdmins(clinic)).isEqualTo(1);
    }

    @Test
    void revoke_twice_is409() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        Member invited = staff.pending(clinic, StaffType.RECEPTIONIST);

        revoke(admin.auth(), nurse.grantId(), "first").andExpect(status().isNoContent());
        revoke(admin.auth(), nurse.grantId(), "second")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_ACTIVE"));
        revoke(admin.auth(), invited.grantId(), "never accepted")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_ACTIVE"));
        assertThat(jdbc.queryForObject("SELECT rejected_reason FROM staff_role WHERE id = ?", String.class,
                nurse.grantId())).isEqualTo("first");
    }

    /** Review focus 5 (TEN-R4, TEN-R8): another facility's grant or user is 404, never 403. */
    @Test
    void anotherFacilitysGrant_is404() throws Exception {
        long clinic = staff.verifiedClinic();
        long other = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member elsewhere = staff.active(other, StaffType.NURSE);

        revoke(admin.auth(), elsewhere.grantId(), "not mine")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/staff/{id}/profile", elsewhere.grantId()).with(admin.auth()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/users/{id}", elsewhere.userId()).with(admin.auth()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        assertThat(staff.status(elsewhere.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void doctorCallingRevoke_is403() throws Exception {
        long clinic = staff.verifiedClinic();
        staff.active(clinic, StaffType.ADMIN);
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member nurse = staff.active(clinic, StaffType.NURSE);

        revoke(doctor.auth(), nurse.grantId(), "no").andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/clinic/staff").with(doctor.auth())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/clinic/staff/pending").with(doctor.auth())).andExpect(status().isForbidden());
        assertThat(staff.status(nurse.grantId())).isEqualTo("ACTIVE");
    }

    /** Ported in part from legacy aPlatformAdminJwt_is403OnPatientAndDocumentEndpoints: the staff routes. */
    @Test
    void platformAdmin_is403OnStaffRoutes() throws Exception {
        long clinic = staff.verifiedClinic();
        Member nurse = staff.active(clinic, StaffType.NURSE);
        RequestPostProcessor operator = platformAdmin(PlatformFixtures.seededAdminId(jdbc));

        mockMvc.perform(get("/api/v1/clinic/staff").with(operator)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/users/{id}", nurse.userId()).with(operator)).andExpect(status().isForbidden());
        revoke(operator, nurse.grantId(), "no").andExpect(status().isForbidden());
    }

    @Test
    void user_isReadableInsideItsFacility_withoutThePasswordHash() throws Exception {
        long clinic = staff.verifiedClinic();
        Member nurse = staff.active(clinic, StaffType.NURSE);
        Member colleague = staff.active(clinic, StaffType.RECEPTIONIST);

        mockMvc.perform(get("/api/v1/users/{id}", colleague.userId()).with(nurse.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(colleague.userId()))
                .andExpect(jsonPath("$.facility_id").value(clinic))
                .andExpect(jsonPath("$.password_hash").doesNotExist());
    }

    @Test
    void staffProfile_isReadableByAnyStaffTypeInTheClinic() throws Exception {
        long clinic = staff.verifiedClinic();
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member receptionist = staff.active(clinic, StaffType.RECEPTIONIST);

        mockMvc.perform(get("/api/v1/staff/{id}/profile", doctor.grantId()).with(receptionist.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staff_role_id").value(doctor.grantId()))
                .andExpect(jsonPath("$.staff_type").value("DOCTOR"))
                .andExpect(jsonPath("$.specialty").value("General Practice"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    // --- Removing a person in one step (disadvantage #5) ---

    @Test
    void removePerson_revokesEveryRole_withTheReason() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member owner = staff.active(clinic, StaffType.ADMIN);
        long ownerDoctor = staff.grant(owner, StaffType.DOCTOR, "ACTIVE");

        removePerson(admin.auth(), owner.personId(), "Left the clinic").andExpect(status().isNoContent());

        assertThat(staff.status(owner.grantId())).isEqualTo("REJECTED");
        assertThat(staff.status(ownerDoctor)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForList("SELECT rejected_reason FROM staff_role WHERE person_id = ?", String.class,
                owner.personId())).containsOnly("Left the clinic");
        verify(emailNotifier, times(1)).notifyStaffRoleRejected(any(Person.class), eq(clinic), eq("Left the clinic"));
    }

    @Test
    void removePerson_cancelsTheirOpenInvite() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        long nurseInvite = staff.grant(doctor, StaffType.NURSE, "PENDING");
        long invite = staff.openInvite(doctor);

        removePerson(admin.auth(), doctor.personId(), "Left the clinic").andExpect(status().isNoContent());

        assertThat(staff.status(doctor.grantId())).isEqualTo("REJECTED");
        assertThat(staff.status(nurseInvite)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT superseded_at IS NOT NULL FROM invite_token WHERE id = ?",
                Boolean.class, invite)).isTrue();
    }

    @Test
    void removePerson_lastAdmin_is409_andChangesNothing() throws Exception {
        long clinic = staff.verifiedClinic();
        Member owner = staff.active(clinic, StaffType.ADMIN);
        long ownerDoctor = staff.grant(owner, StaffType.DOCTOR, "ACTIVE");

        removePerson(owner.auth(), owner.personId(), "stepping down")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        assertThat(staff.status(owner.grantId())).isEqualTo("ACTIVE");
        assertThat(staff.status(ownerDoctor)).isEqualTo("ACTIVE");
        verify(emailNotifier, never()).notifyStaffRoleRejected(any(), anyLong(), any());
    }

    @Test
    void removePerson_lastActiveAdmin_ignoresAnInactiveAdminLogin() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        staff.member(clinic, StaffType.ADMIN, "ACTIVE", false);

        removePerson(admin.auth(), admin.personId(), "stepping down")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        assertThat(staff.status(admin.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void removePerson_self_whenAnotherAdminRemains() throws Exception {
        long clinic = staff.verifiedClinic();
        Member leaving = staff.active(clinic, StaffType.ADMIN);
        Member staying = staff.active(clinic, StaffType.ADMIN);

        removePerson(leaving.auth(), leaving.personId(), "stepping down").andExpect(status().isNoContent());

        assertThat(staff.status(leaving.grantId())).isEqualTo("REJECTED");
        assertThat(staff.status(staying.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void removePerson_inviteOnly_is409_andChangesNothing() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member invited = staff.pending(clinic, StaffType.NURSE);
        long invite = staff.openInvite(invited);

        removePerson(admin.auth(), invited.personId(), "never joined")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_ACTIVE"));
        assertThat(staff.status(invited.grantId())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT superseded_at IS NULL FROM invite_token WHERE id = ?",
                Boolean.class, invite)).isTrue();
    }

    @Test
    void removePerson_alreadyRemoved_is409() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        removePerson(admin.auth(), nurse.personId(), "left").andExpect(status().isNoContent());

        removePerson(admin.auth(), nurse.personId(), "left")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_ACTIVE"));
    }

    @Test
    void removePerson_anotherClinicsPerson_is404() throws Exception {
        long clinic = staff.verifiedClinic();
        long other = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member elsewhere = staff.active(other, StaffType.NURSE);

        removePerson(admin.auth(), elsewhere.personId(), "not ours")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_FOUND"));
        assertThat(staff.status(elsewhere.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void removePerson_requiresAReason() throws Exception {
        long clinic = staff.verifiedClinic();
        Member admin = staff.active(clinic, StaffType.ADMIN);
        Member nurse = staff.active(clinic, StaffType.NURSE);

        removePerson(admin.auth(), nurse.personId(), " ")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(staff.status(nurse.grantId())).isEqualTo("ACTIVE");
    }

    @Test
    void removePerson_byADoctor_is403() throws Exception {
        long clinic = staff.verifiedClinic();
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member nurse = staff.active(clinic, StaffType.NURSE);

        removePerson(doctor.auth(), nurse.personId(), "not allowed").andExpect(status().isForbidden());
        assertThat(staff.status(nurse.grantId())).isEqualTo("ACTIVE");
    }

    private ResultActions removePerson(RequestPostProcessor caller, long personId, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/clinic/staff/people/{id}/remove", personId).with(caller)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"" + reason + "\"}"));
    }

    private ResultActions revoke(RequestPostProcessor caller, long grantId, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/clinic/staff/{id}/revoke", grantId).with(caller)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"" + reason + "\"}"));
    }
}
