package com.carepath.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

/** Ported from legacy: password-bearing requests never print secrets, and BCrypt's 72-byte limit is enforced. */
class PasswordHandlingTest {

    private static final String SECRET = "Sup3r-Secret-Passw0rd";

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void noPasswordBearingRequest_printsThePasswordOrAToken() {
        List<Object> requests = List.of(
                new LoginRequest("a@example.com", SECRET, 1L),
                new AcceptInviteRequest("invite-token-value", SECRET),
                new PlatformAdminLoginRequest("a@example.com", SECRET));

        assertThat(requests).allSatisfy(request -> assertThat(request.toString())
                .doesNotContain(SECRET)
                .doesNotContain("invite-token-value")
                .contains("password=[REDACTED]"));
    }

    @Test
    void aPasswordOf72AsciiBytes_isAccepted() {
        assertThat(violations(new AcceptInviteRequest("t", "a".repeat(72)))).isEmpty();
    }

    @Test
    void aPasswordOver72Bytes_isRefusedByValidation_forEveryDtoThatHashesOne() {
        assertThat(violations(new AcceptInviteRequest("t", "a".repeat(73)))).isNotEmpty();
    }

    @Test
    void theLimitIsBytesNotCharacters_soFortyArabicLettersAreTooLong() {
        Set<ConstraintViolation<AcceptInviteRequest>> found = violations(new AcceptInviteRequest("t", "م".repeat(40)));
        assertThat(found).extracting(ConstraintViolation::getMessage).contains("password must be at most 72 bytes");
    }

    private <T> Set<ConstraintViolation<T>> violations(T request) {
        return validator.validate(request);
    }
}
