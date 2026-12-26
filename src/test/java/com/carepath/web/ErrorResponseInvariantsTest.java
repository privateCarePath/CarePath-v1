package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.carepath.security.RateLimitUnavailableException;
import com.carepath.tenant.TenantIsolationException;
import com.carepath.web.dto.ErrorResponse;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * D7: on every generic handler, {@code code} is always set, and neither the
 * response nor the log ever echoes what the client sent (or what an exception
 * message says). Each handler is driven with a request carrying {@link #MARKER},
 * a plausible national ID, as a value, a parameter, a header-free path segment
 * or an exception message, and the marker must appear in no response body and in
 * no captured log line.
 *
 * <p>No Docker: a standalone MockMvc runs the real Spring MVC exception
 * resolution against {@link GlobalExceptionHandler}.
 */
@ExtendWith(OutputCaptureExtension.class)
class ErrorResponseInvariantsTest {

    static final String MARKER = "29001011234567";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final JsonMapper mapper = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ErrorProbeController())
                .setControllerAdvice(handler)
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .build();
    }

    /** One request per generic handler reachable through MVC, with the marker in it. */
    private List<MockHttpServletResponse> driveMvcHandlers() throws Exception {
        String base = "/api/v1/error-probe";
        List<MockHttpServletResponse> responses = new ArrayList<>();
        // MethodArgumentNotValidException: marker as a rejected value.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + MARKER + "\"}")).andReturn().getResponse());
        // Unknown property: marker as the property NAME.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"" + MARKER + "\":1}")).andReturn().getResponse());
        // Unknown property whose name is plausible and contains the marker.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nid" + MARKER + "\":1}")).andReturn().getResponse());
        // Unreadable body: invalid number for a typed field quotes the value.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"count\":\"" + MARKER + "\"}")).andReturn().getResponse());
        // Unreadable body: not JSON at all.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":" + MARKER + "x")).andReturn().getResponse());
        // Type mismatch on a request parameter.
        responses.add(mvc.perform(get(base + "/typed").param("count", MARKER)).andReturn().getResponse());
        // Missing parameter: the request carries the marker in a different parameter.
        responses.add(mvc.perform(get(base + "/required").param("other", MARKER)).andReturn().getResponse());
        // Unsupported method, with the marker in the query.
        responses.add(mvc.perform(delete(base + "/validate").param("q", MARKER)).andReturn().getResponse());
        // Unsupported media type, marker in the body.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.TEXT_PLAIN)
                .content(MARKER)).andReturn().getResponse());
        // No handler. The marker rides in the query: a standalone DispatcherServlet logs the
        // PATH of an unmapped request itself (its PageNotFound logger), which the running
        // application never does because its resource handler answers instead. A marker in
        // the path is covered by ValidationFailureLeakIT, against the real application.
        responses.add(mvc.perform(get(base + "/nope").param("q", MARKER)).andReturn().getResponse());
        // The catch-all, with the marker in the exception message and its cause.
        responses.add(mvc.perform(get(base + "/boom").param("detail", MARKER)).andReturn().getResponse());
        // TenantIsolationException, with the marker in its message.
        responses.add(mvc.perform(get(base + "/tenant").param("detail", MARKER)).andReturn().getResponse());
        // RateLimitUnavailableException.
        responses.add(mvc.perform(get(base + "/rate-limit")).andReturn().getResponse());
        // AccessDeniedException, with the marker in its message.
        responses.add(mvc.perform(get(base + "/denied").param("detail", MARKER)).andReturn().getResponse());
        // DataIntegrityViolationException, with the marker in its message and cause.
        responses.add(mvc.perform(get(base + "/integrity").param("detail", MARKER)).andReturn().getResponse());
        // A typed header: the marker fails conversion.
        responses.add(mvc.perform(get(base + "/header").header("X-Count", MARKER)).andReturn().getResponse());
        // A missing header; the marker rides in another header.
        responses.add(mvc.perform(get(base + "/header").header("X-Other", MARKER)).andReturn().getResponse());
        // A typed path variable.
        responses.add(mvc.perform(get(base + "/item/" + MARKER + "x")).andReturn().getResponse());
        // A constraint message that interpolates ${validatedValue}, through the real validator.
        responses.add(mvc.perform(post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"abc\",\"tag\":\"" + MARKER + "\"}")).andReturn().getResponse());
        // Method validation of a request parameter, same interpolation.
        responses.add(mvc.perform(get(base + "/short").param("q", MARKER)).andReturn().getResponse());
        // Not acceptable: the client asks for XML from a JSON-only endpoint.
        responses.add(mvc.perform(get(base + "/json-only").accept(MediaType.TEXT_XML)
                .header("X-Other", MARKER)).andReturn().getResponse());
        // ResponseStatusException with the marker in its reason.
        responses.add(mvc.perform(get(base + "/status").param("detail", MARKER)).andReturn().getResponse());
        // AuthenticationException with the marker in its message.
        responses.add(mvc.perform(get(base + "/auth").param("detail", MARKER)).andReturn().getResponse());
        return responses;
    }

    /** ConstraintViolationException is raised by method validation, not by MVC resolution. */
    private ResponseEntity<ErrorResponse> constraintViolation() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        Set<ConstraintViolation<ErrorProbeController.ProbeRequest>> violations =
                validator.validate(new ErrorProbeController.ProbeRequest(MARKER, null, null));
        assertThat(violations).isNotEmpty();
        return handler.handleConstraintViolation(new ConstraintViolationException(violations));
    }

    @Test
    void codeIsAlwaysSet() throws Exception {
        List<MockHttpServletResponse> responses = driveMvcHandlers();
        for (MockHttpServletResponse response : responses) {
            ErrorResponse body = mapper.readValue(response.getContentAsString(), ErrorResponse.class);
            assertThat(body.code()).as("code of %s", response.getContentAsString()).isNotBlank();
            assertThat(body.message()).as("message of %s", response.getContentAsString()).isNotBlank();
            assertThat(body.status()).isEqualTo(response.getStatus());
        }
        assertThat(constraintViolation().getBody().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(handler.handleAccessDenied(new AccessDeniedException("x")).getBody().code())
                .isEqualTo("FORBIDDEN");
    }

    @Test
    void everyHandlerMapsToItsDocumentedStatusAndCode() throws Exception {
        List<MockHttpServletResponse> responses = driveMvcHandlers();
        List<String> expected = List.of(
                "400 VALIDATION_ERROR", "400 UNKNOWN_FIELD", "400 UNKNOWN_FIELD", "400 MALFORMED_REQUEST",
                "400 MALFORMED_REQUEST", "400 INVALID_PARAMETER", "400 MISSING_PARAMETER",
                "405 METHOD_NOT_ALLOWED", "415 UNSUPPORTED_MEDIA_TYPE", "404 NOT_FOUND",
                "500 INTERNAL_ERROR", "500 INTERNAL_ERROR", "503 RATE_LIMIT_UNAVAILABLE", "403 FORBIDDEN",
                "409 CONFLICT", "400 INVALID_PARAMETER", "400 MISSING_PARAMETER", "400 INVALID_PARAMETER",
                "400 VALIDATION_ERROR", "400 VALIDATION_ERROR", "406 NOT_ACCEPTABLE", "409 CONFLICT",
                "401 UNAUTHORIZED");
        List<String> actual = new ArrayList<>();
        for (MockHttpServletResponse response : responses) {
            ErrorResponse body = mapper.readValue(response.getContentAsString(), ErrorResponse.class);
            actual.add(response.getStatus() + " " + body.code());
        }
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void messageNeverEchoesInput(CapturedOutput output) throws Exception {
        List<String> bodies = new ArrayList<>();
        for (MockHttpServletResponse response : driveMvcHandlers()) {
            bodies.add(response.getContentAsString());
        }
        bodies.add(mapper.writeValueAsString(constraintViolation().getBody()));
        bodies.add(mapper.writeValueAsString(handler.handleAccessDenied(
                new AccessDeniedException(MARKER)).getBody()));
        bodies.add(mapper.writeValueAsString(handler.handleNoHandler(
                new org.springframework.web.servlet.resource.NoResourceFoundException(
                        org.springframework.http.HttpMethod.GET, "/", "nope-" + MARKER)).getBody()));
        bodies.add(mapper.writeValueAsString(handler.handleTenantIsolation(
                new TenantIsolationException(MARKER)).getBody()));
        bodies.add(mapper.writeValueAsString(handler.handleRateLimitUnavailable(
                new RateLimitUnavailableException()).getBody()));
        bodies.add(mapper.writeValueAsString(handler.handleUnexpected(
                new RuntimeException("national_id=" + MARKER, new RuntimeException(MARKER))).getBody()));

        for (String body : bodies) {
            assertThat(body).doesNotContain(MARKER);
        }
        assertThat(output.getAll()).doesNotContain(MARKER);
    }

    @Test
    void aValidatedValueInterpolatedIntoAMessageIsReplaced() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/api/v1/error-probe/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"abc\",\"tag\":\"" + MARKER + "\"}")).andReturn().getResponse();
        ErrorResponse body = mapper.readValue(response.getContentAsString(), ErrorResponse.class);

        assertThat(body.fieldErrors()).containsEntry("tag", "Invalid value");
        assertThat(response.getContentAsString()).doesNotContain(MARKER);

        MockHttpServletResponse param = mvc.perform(get("/api/v1/error-probe/short").param("q", MARKER))
                .andReturn().getResponse();
        ErrorResponse paramBody = mapper.readValue(param.getContentAsString(), ErrorResponse.class);
        assertThat(paramBody.fieldErrors()).containsEntry("q", "Invalid value");
    }

    @Test
    void theMarkerIsActuallyInTheRequests() throws Exception {
        // Guards the test itself: the unreadable-body and unknown-field cases must
        // be refused for the reason intended, not for an unrelated one.
        MockHttpServletResponse unknown = mvc.perform(post("/api/v1/error-probe/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nid" + MARKER + "\":1}")).andReturn().getResponse();
        assertThat(unknown.getContentAsString()).contains("UNKNOWN_FIELD");
    }

    @Test
    void anUnrecognisedFieldNameIsEchoedOnlyWhenItLooksLikeAFieldName() throws Exception {
        MockHttpServletResponse plain = mvc.perform(post("/api/v1/error-probe/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"birth_date\":\"1998-05-12\"}")).andReturn().getResponse();
        ErrorResponse body = mapper.readValue(plain.getContentAsString(), ErrorResponse.class);
        assertThat(body.fieldErrors()).containsKey("birth_date");
    }

    @Test
    void aBindingFailureOrRejectedValueNeverReachesAFieldErrorValue() {
        var bindingResult = new org.springframework.validation.BeanPropertyBindingResult(new Object(), "t");
        bindingResult.addError(new org.springframework.validation.FieldError("t", "age", MARKER, true,
                new String[] {"typeMismatch"}, null, "Failed to convert 'age' value " + MARKER));
        bindingResult.addError(new org.springframework.validation.FieldError("t", "name", MARKER, false,
                new String[] {"Pattern"}, null, "name " + MARKER + " is invalid"));
        var ex = new org.springframework.web.bind.MethodArgumentNotValidException(
                new org.springframework.core.MethodParameter(
                        ErrorResponseInvariantsTest.class.getDeclaredMethods()[0], -1), bindingResult);

        ErrorResponse body = handler.handleValidation(ex).getBody();

        assertThat(body.fieldErrors()).containsOnlyKeys("age", "name");
        assertThat(body.fieldErrors().values()).noneMatch(v -> v.contains(MARKER));
    }
}
