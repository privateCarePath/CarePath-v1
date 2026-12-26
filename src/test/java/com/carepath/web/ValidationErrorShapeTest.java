package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Set;

import com.carepath.web.dto.ErrorResponse;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;

/**
 * The field-level validation family (Bean Validation, an unrecognised field) must
 * render {@code error} as the same machine-readable code carried in {@code code},
 * not the bare HTTP reason phrase, so a client branching on one field also gets
 * the right value from the other. Exercises the {@link GlobalExceptionHandler}
 * methods directly, with no servlet round trip and no Docker.
 *
 * <p>Ported from legacy. The legacy cases for domain exceptions
 * (missing required field, invalid national ID, e-mail conflict) return with the
 * phases that own those exceptions; the field-error family is covered here by
 * Bean Validation, a method-level constraint violation and an unknown field.
 */
class ValidationErrorShapeTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void beanValidationFailure_errorMatchesCode() throws Exception {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "target");
        bindingResult.addError(new FieldError("target", "name", "name is required"));
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(dummyMethodParameter(), bindingResult);

        ResponseEntity<ErrorResponse> response = handler.handleValidation(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.error()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.message()).isEqualTo("Validation failed");
        assertThat(body.fieldErrors()).containsEntry("name", "name is required");
    }

    @Test
    void constraintViolation_errorMatchesCode() {
        Set<ConstraintViolation<Named>> violations = Validation.buildDefaultValidatorFactory().getValidator()
                .validate(new Named(""));

        ResponseEntity<ErrorResponse> response =
                handler.handleConstraintViolation(new ConstraintViolationException(violations));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.error()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.fieldErrors()).containsKey("name");
    }

    @Test
    void camelCaseFieldsAreReportedInSnakeCase() throws Exception {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "target");
        bindingResult.addError(new FieldError("target", "fullName", "full name is required"));
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(dummyMethodParameter(), bindingResult);

        assertThat(handler.handleValidation(ex).getBody().fieldErrors()).containsKey("full_name");
    }

    @Test
    void unrecognisedField_errorMatchesCode() throws Exception {
        JsonMapper strict = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();

        UnrecognizedPropertyException cause;
        try {
            strict.readValue("{\"birth_date\":\"1998-05-12\"}", Named.class);
            throw new AssertionError("expected UnrecognizedPropertyException");
        } catch (UnrecognizedPropertyException e) {
            cause = e;
        }
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException("could not read body", cause,
                new MockHttpInputMessage(new byte[0]));

        ResponseEntity<ErrorResponse> response = handler.handleUnreadable(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.error()).isEqualTo("UNKNOWN_FIELD");
        assertThat(body.code()).isEqualTo("UNKNOWN_FIELD");
        assertThat(body.message()).doesNotContain("birth_date");
        assertThat(body.fieldErrors()).containsKey("birth_date");
    }

    /** The other family: no {@code fieldErrors}, and {@code error} stays the plain reason phrase. */
    @Test
    void nonFieldFailure_keepsTheReasonPhraseInError() {
        ResponseEntity<ErrorResponse> response = handler.handleMissingParameter(
                new MissingServletRequestParameterException("needed", "String"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.error()).isEqualTo("Bad Request");
        assertThat(body.code()).isEqualTo("MISSING_PARAMETER");
        assertThat(body.fieldErrors()).isNull();
    }

    private static MethodParameter dummyMethodParameter() throws NoSuchMethodException {
        Method method = ValidationErrorShapeTest.class.getDeclaredMethod("dummyTarget", Named.class);
        return new MethodParameter(method, 0);
    }

    @SuppressWarnings("unused")
    private static void dummyTarget(Named body) {
    }

    record Named(@NotBlank String name) {
    }
}
