package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.carepath.support.VisitFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** STP-3, 10 and 12: people who left the clinic, and their way back with the same email. */
@AutoConfigureMockMvc
class FormerStaffIT extends IntegrationTest {

    private static final String OLD = "Old-Password-1";
    private static final String NEW = "New-Password-2";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    ArabicNameNormalizer names;
    @Autowired
    NationalIdHasher hasher;

    private StaffFixtures staff;
    private long clinic;
    private Member admin;
    private Member doctor;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        admin = staff.active(clinic, StaffType.ADMIN);
        doctor = staff.active(clinic, StaffType.DOCTOR);
        staff.password(doctor, OLD, encoder);
    }

    @Test
    void aRemovedPerson_isFormer_andComesBack() throws Exception {
        Member desk = staff.active(clinic, StaffType.RECEPTIONIST);
        long patient = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher)
                .register(desk.auth(), PatientFixtures.nationalId(1972), "Mona Ali", "01001234567");
        new VisitFixtures(mockMvc, mapper).record(doctor.auth(), patient, "Flu");
        assertThat(former()).isEmpty();
        remove(doctor);

        JsonNode entry = former().get(0);
        assertThat(entry.get("person_id").asLong()).isEqualTo(doctor.personId());
        assertThat(entry.get("full_name").asText()).isEqualTo("Staff Person");
        assertThat(entry.get("email").asText()).isEqualTo(staff.email(doctor));
        assertThat(entry.get("roles").toString()).isEqualTo("[\"DOCTOR\"]");
        assertThat(entry.size()).isEqualTo(4);

        JsonNode invite = json(again(doctor.personId(), "General Practice", "ADMIN", "DOCTOR")
                .andExpect(status().isCreated()));
        assertThat(invite.get("user_id").asLong()).isEqualTo(doctor.userId());
        assertThat(former()).isEmpty();
        assertThat(json(call(admin.auth(), "/api/v1/clinic/staff/pending"))).hasSize(2);
        login(doctor, OLD).andExpect(status().isUnauthorized());

        accept(InviteIT.token(invite)).andExpect(status().isOk());

        login(doctor, OLD).andExpect(status().isUnauthorized());
        login(doctor, NEW).andExpect(status().isOk());
        JsonNode page = json(call(admin.auth(), "/api/v1/clinic/staff/people/" + doctor.personId()));
        assertThat(page.get("roles").findValuesAsText("staff_type")).containsExactly("ADMIN", "DOCTOR");
        assertThat(page.get("visits_recorded").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT password_link_by FROM app_user WHERE id = ?", Long.class, doctor.userId()))
                .isEqualTo(admin.userId());
    }

    @Test
    void cancellingAnInviteAgain_putsThemBack() throws Exception {
        remove(doctor);
        long role = json(again(doctor.personId(), null, "NURSE")).get("staff_role_id").asLong();
        send(admin.auth(), "/api/v1/clinic/staff/" + role + "/cancel", Map.of()).andExpect(status().isNoContent());

        assertThat(former().get(0).get("roles").toString()).isEqualTo("[\"DOCTOR\"]");
        login(doctor, OLD).andExpect(status().isUnauthorized());
    }

    /** Review Focus 2: nobody is in two tabs. */
    @Test
    void whoIsNotFormer() throws Exception {
        staff.pending(clinic, StaffType.NURSE);
        long cancelled = staff.pending(clinic, StaffType.NURSE).grantId();
        send(admin.auth(), "/api/v1/clinic/staff/" + cancelled + "/cancel", Map.of()).andExpect(status().isNoContent());
        staff.member(staff.verifiedClinic(), StaffType.NURSE, "REJECTED", true);
        long nurseToo = staff.grant(doctor, StaffType.NURSE, "ACTIVE");
        send(admin.auth(), "/api/v1/clinic/staff/" + nurseToo + "/revoke", Map.of("reason", "only a doctor now"))
                .andExpect(status().isNoContent());

        assertThat(former()).isEmpty();
    }

    @Test
    void inviteAgain_refusals() throws Exception {
        Member invited = staff.pending(clinic, StaffType.NURSE);
        for (Member here : List.of(doctor, invited)) {
            again(here.personId(), null, "NURSE").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("STAFF_STILL_HERE"));
        }
        Member cancelled = staff.pending(clinic, StaffType.NURSE);
        send(admin.auth(), "/api/v1/clinic/staff/" + cancelled.grantId() + "/cancel", Map.of());
        Member elsewhere = staff.member(staff.verifiedClinic(), StaffType.NURSE, "REJECTED", true);
        for (long person : new long[] {cancelled.personId(), elsewhere.personId(), 999_999_999L}) {
            again(person, null, "NURSE").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("STAFF_ROLE_NOT_FOUND"));
        }
        remove(doctor);
        again(doctor.personId(), " ", "DOCTOR").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCTOR_SPECIALTY_REQUIRED"));
        again(doctor.personId(), null).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        again(doctor.personId(), null, "NURSE", "NURSE").andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(former()).hasSize(1);
    }

    @Test
    void onlyAnAdministrator() throws Exception {
        remove(doctor);
        String invite = "/api/v1/clinic/staff/people/" + doctor.personId() + "/invite";
        List<RequestPostProcessor> others = List.of(staff.active(clinic, StaffType.DOCTOR).auth(),
                staff.active(clinic, StaffType.NURSE).auth(), staff.active(clinic, StaffType.RECEPTIONIST).auth(),
                TestAuthentication.platformAdmin(1));
        for (RequestPostProcessor other : others) {
            call(other, "/api/v1/clinic/staff/former").andExpect(status().isForbidden());
            send(other, invite, Map.of("staff_types", List.of("NURSE"))).andExpect(status().isForbidden());
        }
    }

    @Test
    void twoAdministratorsAtOnce_oneInvite() throws Exception {
        Member second = staff.active(clinic, StaffType.ADMIN);
        remove(doctor);
        String path = "/api/v1/clinic/staff/people/" + doctor.personId() + "/invite";
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> calls = new ArrayList<>();
            // Different roles, so that no unique index stops the second one.
            for (Member caller : List.of(admin, second)) {
                String role = caller == admin ? "NURSE" : "RECEPTIONIST";
                calls.add(pool.submit(() -> {
                    start.await();
                    return send(caller.auth(), path, Map.of("staff_types", List.of(role)))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> call : calls) {
                statuses.add(call.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invite_token WHERE user_id = ? AND used_at IS NULL "
                + "AND superseded_at IS NULL", Integer.class, doctor.userId())).isEqualTo(1);
    }

    private void remove(Member member) throws Exception {
        send(admin.auth(), "/api/v1/clinic/staff/people/" + member.personId() + "/remove", Map.of("reason", "left"))
                .andExpect(status().isNoContent());
    }

    private ResultActions again(long person, String specialty, String... types) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("staff_types", List.of(types)));
        body.put("specialty", specialty);
        return send(admin.auth(), "/api/v1/clinic/staff/people/" + person + "/invite", body);
    }

    private JsonNode former() throws Exception {
        return json(call(admin.auth(), "/api/v1/clinic/staff/former").andExpect(status().isOk()));
    }

    private ResultActions login(Member member, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", staff.email(member), "password", password,
                        "facility_id", clinic))));
    }

    private ResultActions accept(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", token, "password", NEW))));
    }

    private ResultActions call(RequestPostProcessor auth, String path) throws Exception {
        return mockMvc.perform(get(path).with(auth));
    }

    private ResultActions send(RequestPostProcessor auth, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post(path).with(auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
