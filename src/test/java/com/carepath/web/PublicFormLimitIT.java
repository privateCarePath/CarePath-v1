package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.security.TurnstileFilter;
import com.carepath.security.TurnstileVerifier;
import com.carepath.security.TurnstileVerifier.Verdict;
import com.carepath.service.PasswordResetService;
import com.carepath.support.IntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The limiter, the robot check and the controller together, as a request meets them: what one of
 * them spends or reads must agree with the others (fresh review of the forgotten-password work).
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"carepath.security.rate-limit.enabled=true",
        "carepath.security.turnstile.enabled=true"})
class PublicFormLimitIT extends IntegrationTest {

    private static final AtomicInteger NEXT = new AtomicInteger(1);
    private static final String FORGOT = "/api/v1/auth/forgot-password";

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private TurnstileVerifier verifier;
    @MockitoBean
    private PasswordResetService resets;

    private final String email = "limit-" + UUID.randomUUID() + "@example.test";

    @BeforeEach
    void theCheckReadsTheToken() {
        when(verifier.verify(any(), any(), any())).thenReturn(Verdict.failed(List.of("invalid")));
        when(verifier.verify(eq("good"), any(), any())).thenReturn(Verdict.passed());
    }

    /** A stranger without a passing check must not use up the person's three emails an hour. */
    @Test
    void failedChecks_spendNothingOfThePersonsAllowance() throws Exception {
        for (int i = 0; i < 5; i++) {
            send(FORGOT, "bad", "application/json", body(email)).andExpect(status().isForbidden());
        }
        for (int i = 0; i < 3; i++) {
            send(FORGOT, "good", "application/json", body(email)).andExpect(status().isAccepted());
        }
        send(FORGOT, "good", "application/json", body(email)).andExpect(status().isTooManyRequests());
        verify(resets, times(3)).request(anyLong(), any());
    }

    @Test
    void failedChecks_doNotKeepAPersonFromSigningIn() throws Exception {
        String login = "{\"facility_id\":1,\"email\":\"" + email + "\",\"password\":\"Wrong-Pass-1\"}";
        for (int i = 0; i < 6; i++) {
            send("/api/v1/auth/login", "bad", "application/json", utf8(login)).andExpect(status().isForbidden());
        }
        send("/api/v1/auth/login", "good", "application/json", utf8(login)).andExpect(status().isUnauthorized());
    }

    /** Spring decodes the body with the charset the request names; the limiter reads UTF-8. */
    @ParameterizedTest
    @ValueSource(strings = {"IBM037", "IBM1047", "ISO-8859-1", "UTF-16LE"})
    void anotherTextEncoding_isRefused_neverAWayAroundTheLimit(String charset) throws Exception {
        send(FORGOT, "good", "application/json;charset=" + charset,
                new String(body(email), StandardCharsets.UTF_8).getBytes(Charset.forName(charset)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        verify(resets, never()).request(anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json;charset=UTF-8", "application/json; charset=\"utf-8\""})
    void utf8NamedOutright_isAccepted(String type) throws Exception {
        send(FORGOT, "good", type, body(email)).andExpect(status().isAccepted());
    }

    /** Whichever of the two the controller would take, the limiter could have counted the other. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"facility_id\":1,\"email\":\"%s\",\"email\":\"other@example.test\"}",
            "{\"email\":\"other@example.test\",\"facility_id\":1,\"email\":\"%s\"}",
            "{\"email\":\"%s\",\"facility_id\":1,\"facility_id\":2}"})
    void aFieldGivenTwice_isRefused(String json) throws Exception {
        send(FORGOT, "good", "application/json", utf8(json.formatted(email)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        verify(resets, never()).request(anyLong(), any());
    }

    @Test
    void aMissingField_stillGetsTheFormsOwnMessage() throws Exception {
        send(FORGOT, "good", "application/json", utf8("{\"facility_id\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private static byte[] body(String email) {
        return utf8("{\"facility_id\":1,\"email\":\"" + email + "\"}");
    }

    private static byte[] utf8(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    /** Each request from an address of its own, so only the account's allowance is in play. */
    private ResultActions send(String path, String token, String type, byte[] body) throws Exception {
        int n = NEXT.getAndIncrement();
        assertThat(n).isLessThan(250);
        return mockMvc.perform(post(path).with(r -> {
            r.setRemoteAddr("198.18.7." + n);
            return r;
        }).header(TurnstileFilter.TOKEN_HEADER, token).header("Content-Type", type).content(body));
    }
}
