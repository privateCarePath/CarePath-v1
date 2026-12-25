package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import com.carepath.domain.StaffType;
import com.carepath.mail.MailNotSentException;
import com.carepath.support.IntegrationTest;
import com.carepath.support.RecordingMail;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** SER-1, 2, 9 and 10: a staff member confirms their own email with a code sent to it. */
@AutoConfigureMockMvc
@Import(RecordingMail.Config.class)
@ExtendWith(OutputCaptureExtension.class)
class EmailConfirmationIT extends IntegrationTest {

    private static final Pattern CODE = Pattern.compile("(?m)^(\\d{6})$");

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    RecordingMail mail;

    private StaffFixtures staff;
    private long clinic;
    private Member nurse;

    @BeforeEach
    void setUp() {
        mail.reset();
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        nurse = staff.active(clinic, StaffType.NURSE);
    }

    @Test
    void theCodeInTheEmail_confirms(CapturedOutput output) throws Exception {
        assertThat(confirmed(nurse)).isFalse();

        String code = newCode(nurse);
        String clinicName = jdbc.queryForObject("SELECT name FROM facility WHERE id = ?", String.class, clinic);
        assertThat(mail.to(staff.email(nurse)).getFirst().text()).contains(clinicName).doesNotContain("Staff Person");
        assertThat(jdbc.queryForObject("SELECT code_hash FROM email_code WHERE user_id = ?", String.class, nurse.userId()))
                .doesNotContain(code);
        assertThat(confirmed(nurse)).as("only sent").isFalse();

        confirm(nurse, code).andExpect(status().isNoContent());
        assertThat(confirmed(nurse)).isTrue();
        // A second tap on the button, and a page that didn't know yet, are no error and send nothing.
        confirm(nurse, code).andExpect(status().isNoContent());
        send(nurse).andExpect(status().isNoContent());
        assertThat(mail.to(staff.email(nurse))).hasSize(1);
        assertThat(output.getAll()).doesNotContain(code, staff.email(nurse));
    }

    @Test
    void aWrongCode_isRefused_andTheFifthKillsTheRightOne() throws Exception {
        String code = newCode(nurse);
        for (int i = 0; i < 5; i++) {
            confirm(nurse, wrong(code)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("EMAIL_CODE_WRONG"));
        }
        confirm(nurse, code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("EMAIL_CODE_WRONG"));
        assertThat(confirmed(nurse)).isFalse();
    }

    @Test
    void wrongCodesSentAtOnce_eachCount() throws Exception {
        String wrong = wrong(newCode(nurse));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            Callable<Integer> one = () -> {
                start.await();
                return confirm(nurse, wrong).andReturn().getResponse().getStatus();
            };
            var answers = List.of(pool.submit(one), pool.submit(one), pool.submit(one), pool.submit(one));
            start.countDown();
            for (var answer : answers) {
                assertThat(answer.get()).isEqualTo(400);
            }
        }
        assertThat(jdbc.queryForObject("SELECT tries FROM email_code WHERE user_id = ?", Integer.class, nurse.userId()))
                .isEqualTo(4);
    }

    @Test
    void anExpiredCode_isRefused() throws Exception {
        String code = newCode(nurse);
        Double minutes = jdbc.queryForObject("SELECT extract(epoch FROM expires_at - now()) / 60 FROM email_code "
                + "WHERE user_id = ?", Double.class, nurse.userId());
        assertThat(minutes).isBetween(14.0, 15.0);
        jdbc.update("UPDATE email_code SET expires_at = now() - interval '1 second' WHERE user_id = ?", nurse.userId());
        confirm(nurse, code).andExpect(status().isBadRequest());
        assertThat(confirmed(nurse)).isFalse();
    }

    @Test
    void aNewCode_replacesTheOld_andStartsTheTriesAgain() throws Exception {
        String old = newCode(nurse);
        for (int i = 0; i < 5; i++) {
            confirm(nurse, wrong(old));
        }
        String code = newCode(nurse);
        if (!old.equals(code)) {
            confirm(nurse, old).andExpect(status().isBadRequest());
        }
        confirm(nurse, code).andExpect(status().isNoContent());
        assertThat(confirmed(nurse)).isTrue();
    }

    /** Review Focus 3: whoever gets a code that isn't theirs can do nothing with it, signed in or not. */
    @Test
    void anotherLoginsCode_confirmsNothing() throws Exception {
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        String code = newCode(nurse);
        confirm(doctor, code).andExpect(status().isBadRequest());
        String own = newCode(doctor);
        if (!own.equals(code)) {
            confirm(doctor, code).andExpect(status().isBadRequest());
        }
        assertThat(confirmed(doctor)).isFalse();
        assertThat(confirmed(nurse)).isFalse();
        mockMvc.perform(post("/api/v1/me/email-code/confirm").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("code", code)))).andExpect(status().isUnauthorized());
    }

    /** The same person at another clinic is another login, with its own email to confirm. */
    @Test
    void confirming_isPerLogin() throws Exception {
        Member there = staff.alsoIn(staff.verifiedClinic(), nurse, StaffType.NURSE);
        confirm(nurse, newCode(nurse)).andExpect(status().isNoContent());
        assertThat(confirmed(there)).isFalse();
    }

    @Test
    void theFourthCodeInAnHour_is429() throws Exception {
        for (int i = 0; i < 3; i++) {
            send(nurse).andExpect(status().isNoContent());
        }
        send(nurse).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        assertThat(mail.to(staff.email(nurse))).hasSize(3);
        send(staff.active(clinic, StaffType.NURSE)).andExpect(status().isNoContent());
    }

    @Test
    void whenTheMailFails_itSaysSo(CapturedOutput output) throws Exception {
        mail.before(() -> {
            throw new MailNotSentException("http-429");
        });
        send(nurse).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("EMAIL_NOT_SENT"));
        assertThat(confirmed(nurse)).isFalse();
        assertThat(output.getAll()).contains("user #" + nurse.userId(), "http-429").doesNotContain(staff.email(nurse));
    }

    /** Review Focus 1: a slow provider holds this request only, not a database connection or the login's row. */
    @Test
    void whileTheMailIsOnItsWay_nothingIsLocked() throws Exception {
        mail.before(() -> jdbc.update("SET lock_timeout = '2s'; UPDATE app_user SET full_name = full_name WHERE id = "
                + nurse.userId() + "; RESET lock_timeout"));
        send(nurse).andExpect(status().isNoContent());
    }

    @Test
    void whenMailIsOff_theProfileLeavesItOut_andNoCodeIsMade() throws Exception {
        mail.turnOff();
        assertThat(profile(nurse).has("email_confirmed")).isFalse();
        send(nurse).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("EMAIL_NOT_SENT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_code WHERE user_id = ?", Integer.class, nurse.userId()))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12345", "1234567", "12345a", "١٢٣٤٥٦"})
    void somethingElseThanSixDigits_is400(String code) throws Exception {
        newCode(nurse);
        confirm(nurse, code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void aPendingClinicsAdmin_canConfirm() throws Exception {
        long waiting = staff.verifiedClinic();
        jdbc.update("UPDATE facility SET verification_status = 'PENDING' WHERE id = ?", waiting);
        Member owner = staff.active(waiting, StaffType.ADMIN);
        confirm(owner, newCode(owner)).andExpect(status().isNoContent());
        assertThat(confirmed(owner)).isTrue();
    }

    private String newCode(Member member) throws Exception {
        send(member).andExpect(status().isNoContent());
        var matcher = CODE.matcher(mail.to(staff.email(member)).getLast().text());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    private ResultActions send(Member member) throws Exception {
        return mockMvc.perform(post("/api/v1/me/email-code").with(member.auth()));
    }

    private ResultActions confirm(Member member, String code) throws Exception {
        return mockMvc.perform(post("/api/v1/me/email-code/confirm").with(member.auth())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code", code))));
    }

    private boolean confirmed(Member member) throws Exception {
        return profile(member).get("email_confirmed").asBoolean();
    }

    private JsonNode profile(Member member) throws Exception {
        return mapper.readTree(mockMvc.perform(get("/api/v1/me/profile").with(member.auth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
