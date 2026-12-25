package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.TestAuthentication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** LIC-5 to 8, 14 and 15: a doctor sends their syndicate number and sees where it stands. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class MyLicenceIT extends IntegrationTest {

    private static final String LICENCE = "/api/v1/me/licence";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;

    private StaffFixtures staff;
    private long clinic;
    private Member doctor;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        doctor = staff.uncheckedDoctor(clinic);
    }

    @Test
    void aNewDoctor_hasSentNothing() throws Exception {
        assertThat(fields(json(mine(doctor).andExpect(status().isOk())))).containsExactly("status");
        mine(doctor).andExpect(jsonPath("$.status").value("NOT_SENT"));
    }

    @Test
    void send_waitsForTheOperator(CapturedOutput output) throws Exception {
        JsonNode sent = json(send(doctor, "DENTISTS", " 204-417b ").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));

        assertThat(fields(sent)).containsExactlyInAnyOrder("status", "syndicate", "number", "sent_at");
        assertThat(sent.get("status").asText()).isEqualTo("PENDING");
        assertThat(sent.get("syndicate").asText()).isEqualTo("DENTISTS");
        assertThat(sent.get("number").asText()).isEqualTo("204-417b");
        assertThat(json(mine(doctor).andExpect(header().string("Cache-Control", "no-store")))).isEqualTo(sent);
        assertThat(jdbc.queryForMap("SELECT clinic_id, app_user_id, number_key FROM doctor_licence WHERE app_user_id = ?",
                doctor.userId())).containsEntry("clinic_id", clinic).containsEntry("number_key", "204417B");
        assertThat(output.getAll()).doesNotContain("204-417b").doesNotContain("204417B");
    }

    @ParameterizedTest
    @ValueSource(strings = {"٢٠٤٤١٧", "۲۰۴۴۱۷"})
    void arabicAndPersianDigits_areStoredAsAscii(String typed) throws Exception {
        send(doctor, "DOCTORS", typed).andExpect(status().isOk()).andExpect(jsonPath("$.number").value("204417"));
    }

    @Test
    void anotherNumber_replacesTheOneWaiting() throws Exception {
        send(doctor, "DOCTORS", "204417").andExpect(status().isOk());
        send(doctor, "DOCTORS", "204418").andExpect(status().isOk()).andExpect(jsonPath("$.number").value("204418"));
        // The same number at another syndicate is another licence.
        send(doctor, "DENTISTS", "204418").andExpect(jsonPath("$.syndicate").value("DENTISTS"));

        assertThat(states(doctor)).containsExactly("REPLACED", "REPLACED", "PENDING");
        mine(doctor).andExpect(jsonPath("$.syndicate").value("DENTISTS"));
    }

    @Test
    void theSameNumberAgain_changesNothing() throws Exception {
        JsonNode first = json(send(doctor, "DOCTORS", "204417a"));
        assertThat(json(send(doctor, "DOCTORS", "٢٠٤-417 A").andExpect(status().isOk()))).isEqualTo(first);
        assertThat(states(doctor)).containsExactly("PENDING");
    }

    @Test
    void aVerifiedLicence_cantBeChanged() throws Exception {
        staff.licence(doctor, "VERIFIED", "204417");
        send(doctor, "DOCTORS", "204418").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LICENCE_VERIFIED"));
        send(doctor, "DOCTORS", "204417").andExpect(status().isConflict());
        assertThat(states(doctor)).containsExactly("VERIFIED");
        JsonNode mine = json(mine(doctor));
        assertThat(mine.get("status").asText()).isEqualTo("VERIFIED");
        assertThat(fields(mine)).contains("decided_at").doesNotContain("reason");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REJECTED", "WITHDRAWN"})
    void afterARefusal_theyReadWhy_andCanSendTheSameNumberAgain(String refused) throws Exception {
        staff.licence(doctor, refused, "204417");
        mine(doctor).andExpect(jsonPath("$.status").value(refused))
                .andExpect(jsonPath("$.reason").value("the card is not theirs"));

        send(doctor, "DOCTORS", "204417").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.reason").doesNotExist());
        assertThat(states(doctor)).containsExactly(refused, "PENDING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"29001011234567", "2900101 1234 567", "290-0101-1234567", "٢٩٠٠١٠١١٢٣٤٥٦٧"})
    void aNationalIdAsTheNumber_isRefused_andWrittenNowhere(String nationalId, CapturedOutput output) throws Exception {
        String answer = send(doctor, "DOCTORS", nationalId).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andReturn().getResponse().getContentAsString();

        assertThat(answer).contains("number").doesNotContain(nationalId, "29001011234567");
        assertThat(output.getAll()).doesNotContain(nationalId, "29001011234567");
        assertThat(states(doctor)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "12", "1-2", "1234567890123", "20#417", "رقم ٢٠٤٤١٧"})
    void aNumberThatCantBeOne_is400(String number) throws Exception {
        send(doctor, "DOCTORS", number).andExpect(status().isBadRequest());
        assertThat(states(doctor)).isEmpty();
    }

    @Test
    void aMissingOrUnknownSyndicate_is400() throws Exception {
        send(doctor, null, "204417").andExpect(status().isBadRequest());
        send(doctor, "LAWYERS", "204417").andExpect(status().isBadRequest());
    }

    @Test
    void twoSendsAtOnce_leaveOneWaiting() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<java.util.concurrent.Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String number = "20441" + i;
                Callable<Integer> one = () -> {
                    start.await();
                    return send(doctor, "DOCTORS", number).andReturn().getResponse().getStatus();
                };
                answers.add(pool.submit(one));
            }
            start.countDown();
            for (var answer : answers) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        assertThat(states(doctor)).containsExactlyInAnyOrder("PENDING", "REPLACED", "REPLACED", "REPLACED");
    }

    @Test
    void theSixthInAnHour_is429() throws Exception {
        for (int i = 0; i < 5; i++) {
            send(doctor, "DOCTORS", "20441" + i).andExpect(status().isOk());
        }
        send(doctor, "DOCTORS", "204419").andExpect(status().isTooManyRequests());
        mine(doctor).andExpect(jsonPath("$.number").value("204414"));
        send(staff.uncheckedDoctor(clinic), "DOCTORS", "204419").andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(value = StaffType.class, names = "DOCTOR", mode = EnumSource.Mode.EXCLUDE)
    void someoneWhoIsNoDoctor_is403(StaffType type) throws Exception {
        Member other = staff.active(clinic, type);
        mine(other).andExpect(status().isForbidden());
        send(other, "DOCTORS", "204417").andExpect(status().isForbidden());
    }

    @Test
    void aRevokedDoctor_is403() throws Exception {
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", doctor.grantId());
        send(doctor, "DOCTORS", "204417").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOCTOR_GRANT_REQUIRED"));
        mine(doctor).andExpect(status().isForbidden());
        assertThat(states(doctor)).isEmpty();
    }

    @Test
    void anOwnerWhoIsADoctor_canSendWhileTheClinicIsInReview() throws Exception {
        long pending = PlatformFixtures.completeFacility(jdbc, "PENDING");
        Member owner = staff.active(pending, StaffType.ADMIN);
        staff.grant(owner, StaffType.DOCTOR, "ACTIVE");
        jdbc.update("DELETE FROM doctor_licence WHERE app_user_id = ?", owner.userId());
        var both = TestAuthentication.staff(owner.userId(), owner.personId(), pending, StaffType.ADMIN, StaffType.DOCTOR);

        mockMvc.perform(put(LICENCE).with(both).contentType(MediaType.APPLICATION_JSON)
                .content("{\"syndicate\":\"DOCTORS\",\"number\":\"204417\"}")).andExpect(status().isOk());
        mockMvc.perform(get(LICENCE).with(both)).andExpect(jsonPath("$.status").value("PENDING"));
    }

    private ResultActions mine(Member member) throws Exception {
        return mockMvc.perform(get(LICENCE).with(member.auth()));
    }

    private ResultActions send(Member member, String syndicate, String number) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("syndicate", syndicate);
        body.put("number", number);
        return mockMvc.perform(put(LICENCE).with(member.auth()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private List<String> states(Member member) {
        return jdbc.queryForList("SELECT state FROM doctor_licence WHERE app_user_id = ? ORDER BY id", String.class,
                member.userId());
    }
}
