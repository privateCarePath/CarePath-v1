package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;

import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.carepath.domain.StaffType;
import com.carepath.support.TestAuthentication;

/**
 * A REJECTED value never comes back in the response or goes out in the log, with
 * the whole application running (security chains, tenant filter, real Jackson
 * configuration) rather than a standalone MockMvc.
 *
 * <p>Every way a request carrying a national ID can fail is exercised: Bean
 * Validation, a body Jackson cannot read, an unknown field, a mistyped
 * parameter, an unmapped path, and exceptions whose own message carries the
 * value. Spring's exceptions carry the rejected value in their message
 * ({@code rejected value [...]}); the handlers in {@link GlobalExceptionHandler}
 * answer with fixed strings, and nothing at INFO or WARN prints the exception
 * message. At DEBUG, {@code org.springframework.web} would print it, which is why
 * the prod profile refuses to start with that logger at DEBUG
 * ({@code ProductionLoggingGuard}).
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ValidationFailureLeakIT extends IntegrationTest {

    private static final String MARKER = "29001011234567";
    private static final String BASE = "/api/v1/error-probe";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    private Long verifiedFacility;

    @Test
    void aRejectedNationalIdIsNeitherReturnedNorLogged(CapturedOutput output) throws Exception {
        List<MockHttpServletResponse> responses = new ArrayList<>();
        responses.add(json("{\"name\":\"" + MARKER + "\"}"));
        responses.add(json("{\"name\":\"" + "x".repeat(40) + MARKER + "\"}"));
        responses.add(json("{\"" + MARKER + "\":1}"));
        responses.add(json("{\"count\":\"" + MARKER + "\"}"));
        responses.add(json("{\"name\":" + MARKER + "x"));
        responses.add(mockMvc.perform(get(BASE + "/typed").param("count", MARKER).with(admin()))
                .andReturn().getResponse());
        responses.add(mockMvc.perform(get(BASE + "/nope-" + MARKER).with(admin())).andReturn().getResponse());
        for (String path : List.of("/boom", "/tenant", "/denied", "/integrity")) {
            responses.add(mockMvc.perform(get(BASE + path).param("detail", MARKER).with(admin()))
                    .andReturn().getResponse());
        }
        responses.add(mockMvc.perform(get(BASE + "/rate-limit").with(admin())).andReturn().getResponse());

        for (MockHttpServletResponse response : responses) {
            assertThat(response.getStatus()).as("every one is refused").isBetween(400, 599);
            assertThat(response.getContentAsString()).contains("\"code\"").doesNotContain(MARKER);
        }
        assertThat(output.getAll()).doesNotContain(MARKER);
    }

    private MockHttpServletResponse json(String body) throws Exception {
        return mockMvc.perform(post(BASE + "/validate").with(admin())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    /**
     * An admin of a VERIFIED facility, so the verification gate (A1) lets the
     * request reach the probe: a 403 FACILITY_NOT_VERIFIED would also be a refused
     * response with a code, and would make this test pass without testing anything.
     */
    private RequestPostProcessor admin() {
        if (verifiedFacility == null) {
            verifiedFacility = jdbc.queryForObject("INSERT INTO facility (type, name, verification_status) "
                    + "VALUES ('CLINIC', 'Leak probe', 'VERIFIED') RETURNING id", Long.class);
        }
        return TestAuthentication.staff(1L, 1L, verifiedFacility, StaffType.ADMIN);
    }
}
