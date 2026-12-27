package com.carepath.web;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.carepath.patient.DuplicatePatientException;
import com.carepath.security.RateLimitUnavailableException;
import com.carepath.service.AccountLockedException;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.LicenceTakenException;
import com.carepath.service.ListCapExceededException;
import com.carepath.tenant.TenantIsolationException;
import com.carepath.web.dto.DuplicatePatientResponse;
import com.carepath.web.dto.ErrorResponse;
import com.carepath.web.dto.LicenceTakenResponse;
import com.carepath.service.GenericError;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import org.apache.catalina.connector.ClientAbortException;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns every failure that escapes a controller into the one structured
 * {@link ErrorResponse} shape.
 *
 * <p>Ported from legacy: the generic (framework) handlers only. The domain
 * exception handlers port with the phases that own those exceptions.
 *
 * <p>Two rules on top of legacy (D7):
 * <ol>
 *   <li>{@code code} is always set; every response is built with
 *       {@link ErrorResponse#withCode}.</li>
 *   <li>{@code message} is a constant string, never built from an exception
 *       message, a rejected value, a parameter name or a header. The same goes
 *       for {@code fieldErrors} values. A {@code fieldErrors} <em>key</em> is a
 *       field name, which is acceptable only because {@link #safeKey} refuses a
 *       name that does not look like one. Nothing here logs an exception message
 *       either: a log line carries the exception's class and stack frames, never
 *       its text, because the text is where driver and framework messages quote
 *       the value that was rejected.</li>
 * </ol>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Stands in for a field-error value that could carry the rejected value. */
    private static final String INVALID_VALUE = "Invalid value";

    /** Stands in for a field-error key that does not look like a field name. */
    private static final String UNSAFE_KEY = "_field";

    /** A field name, as a path: identifiers, dots and short numeric indexes. */
    private static final Pattern SAFE_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_.\\[\\]]{0,127}");

    /** Seven or more digits in a row is a number from outside, never a field name. */
    private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\d{7,}");

    private static final int LOGGED_FRAMES = 12;
    private static final Set<String> PATIENT_IDENTITY_CONSTRAINTS =
            Set.of("ux_patient_facility_person", "ux_patient_facility_passport");

    // ---- Validation and malformed requests (400) ---------------------------

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            String message = error.isBindingFailure() ? null : error.getDefaultMessage();
            fieldErrors.putIfAbsent(safeKey(snakeCase(error.getField())),
                    safeValue(message, error.getRejectedValue()));
        }
        return build(HttpStatus.BAD_REQUEST, GenericError.VALIDATION_ERROR.code(), "Validation failed", fieldErrors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(violation -> fieldErrors.putIfAbsent(
                safeKey(snakeCase(lastPathNode(violation.getPropertyPath().toString()))),
                safeValue(violation.getMessage(), violation.getInvalidValue())));
        return build(HttpStatus.BAD_REQUEST, GenericError.VALIDATION_ERROR.code(), "Validation failed", fieldErrors);
    }

    /**
     * A body Jackson could not read. An unrecognised field is named so the client
     * can fix it; any other failure (bad JSON, a value of the wrong type) says
     * only that the body was unreadable, because Jackson's message quotes the value.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadable(HttpMessageNotReadableException ex) {
        if (ex.getCause() instanceof UnrecognizedPropertyException unknown) {
            return build(HttpStatus.BAD_REQUEST, GenericError.UNKNOWN_FIELD.code(),
                    "The request contains a field that this endpoint does not accept",
                    Map.of(safeKey(unknown.getPropertyName()),
                            "This field is not accepted here. If it is derived from the national ID "
                                    + "(birth date, sex, birth governorate), the server determines it."));
        }
        return build(HttpStatus.BAD_REQUEST, GenericError.MALFORMED_REQUEST.code(), "Malformed or unreadable request body");
    }

    /**
     * Method-level validation of a request parameter, header or path variable
     * ({@code @RequestParam @Size ...}). The keys are the declared parameter names
     * and the values are fixed: the constraint's own message is not read.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleHandlerMethodValidation(HandlerMethodValidationException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getParameterValidationResults().forEach(result -> fieldErrors.putIfAbsent(
                safeKey(snakeCase(result.getMethodParameter().getParameterName())), INVALID_VALUE));
        return build(HttpStatus.BAD_REQUEST, GenericError.VALIDATION_ERROR.code(), "Validation failed", fieldErrors);
    }

    /** A missing header or other required request value (a missing request parameter has its own handler). */
    @ExceptionHandler(ServletRequestBindingException.class)
    public ResponseEntity<ErrorResponse> handleRequestBinding(ServletRequestBindingException ex) {
        return build(HttpStatus.BAD_REQUEST, GenericError.MISSING_PARAMETER.code(), "A required request value is missing");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return build(HttpStatus.BAD_REQUEST, GenericError.INVALID_PARAMETER.code(), "A request parameter has an invalid value");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex) {
        return build(HttpStatus.BAD_REQUEST, GenericError.MISSING_PARAMETER.code(), "A required request parameter is missing");
    }

    /** An address Tomcat can't take apart: a broken "%" code, or far too many values. It names the status. */
    @ExceptionHandler(InvalidParameterException.class)
    public ResponseEntity<ErrorResponse> handleBrokenAddress(InvalidParameterException ex) {
        HttpStatus status = ErrorCodes.statusOrInternal(ex.getErrorCode());
        return build(status, ErrorCodes.codeFor(status.value()), ErrorCodes.messageFor(status.value()));
    }

    /** Spring Security refuses a form field or header it finds unsafe, such as a name with a control character. */
    @ExceptionHandler(RequestRejectedException.class)
    public ResponseEntity<ErrorResponse> handleRejected(RequestRejectedException ex) {
        return build(HttpStatus.BAD_REQUEST, ErrorCodes.codeFor(400), ErrorCodes.messageFor(400));
    }

    // ---- Routing (404, 405, 415) --------------------------------------------

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, GenericError.METHOD_NOT_ALLOWED.code(),
                "This resource does not support that HTTP method");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return build(HttpStatus.UNSUPPORTED_MEDIA_TYPE, GenericError.UNSUPPORTED_MEDIA_TYPE.code(),
                "Unsupported content type for this endpoint");
    }

    /** Always answered as JSON, whatever the client's Accept header said. */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ErrorResponse> handleNotAcceptable(HttpMediaTypeNotAcceptableException ex) {
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(406, HttpStatus.NOT_ACCEPTABLE.getReasonPhrase(),
                        ErrorCodes.messageFor(406), GenericError.NOT_ACCEPTABLE.code()));
    }

    /** The status is kept; the reason (free text, often built from input) is dropped. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatus(ResponseStatusException ex) {
        HttpStatusCode raw = ex.getStatusCode();
        HttpStatus status = ErrorCodes.statusOrInternal(raw.value());
        return build(status, ErrorCodes.codeFor(status.value()), ErrorCodes.messageFor(status.value()));
    }

    /** Authentication required, raised by method security rather than the filter chain. */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex) {
        return build(HttpStatus.UNAUTHORIZED, GenericError.UNAUTHORIZED.code(), "Authentication is required");
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<ErrorResponse> handleNoHandler(Exception ex) {
        return build(HttpStatus.NOT_FOUND, GenericError.NOT_FOUND.code(), "No such endpoint");
    }

    // ---- Authorization, tenancy, availability -------------------------------

    /** Method-level ({@code @PreAuthorize}) denials; the filter-level path is {@code RestAccessDeniedHandler}. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return build(HttpStatus.FORBIDDEN, GenericError.FORBIDDEN.code(), "You do not have permission to perform this action");
    }

    /**
     * A tenant-isolation breach is a programming or security error, never the
     * caller's fault, so it answers 500 and says nothing about tenants.
     */
    @ExceptionHandler(TenantIsolationException.class)
    public ResponseEntity<ErrorResponse> handleTenantIsolation(TenantIsolationException ex) {
        log.error("Tenant isolation breach: {}", describe(ex));
        return build(HttpStatus.INTERNAL_SERVER_ERROR, GenericError.INTERNAL_ERROR.code(), "An unexpected error occurred");
    }

    /** The rate limiter's store is unreachable; it fails closed. */
    @ExceptionHandler(RateLimitUnavailableException.class)
    public ResponseEntity<ErrorResponse> handleRateLimitUnavailable(RateLimitUnavailableException ex) {
        log.warn("Rate limiting unavailable: {}", describe(ex));
        return build(HttpStatus.SERVICE_UNAVAILABLE, GenericError.RATE_LIMIT_UNAVAILABLE.code(),
                ErrorCodes.RATE_LIMIT_UNAVAILABLE_MESSAGE);
    }

    /**
     * A database integrity violation. The driver's detail line quotes the
     * offending value, so only the constraint's class and frames are logged.
     */
    /** AUTH-R6: too many failed sign-ins for this identity. */
    @ExceptionHandler(AccountLockedException.class)
    public ResponseEntity<ErrorResponse> handleAccountLocked(AccountLockedException ex) {
        long seconds = Math.max(1, ex.retryAfter().toSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(HttpStatus.TOO_MANY_REQUESTS.value(),
                        HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase(),
                        "Too many failed sign-in attempts. Please try again later.", GenericError.ACCOUNT_LOCKED.code()));
    }

    /** A service refusal with a fixed status, code and constant message. */
    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ErrorResponse> handleDomain(DomainException ex) {
        DomainError error = ex.error();
        return build(error.status(), error.name(), error.message());
    }

    /** STF-R25: a capped list overflowed. Logged with its name; the response stays generic. */
    @ExceptionHandler(ListCapExceededException.class)
    public ResponseEntity<ErrorResponse> handleListCapExceeded(ListCapExceededException ex) {
        log.error("List cap exceeded [{}]", ex.listName());
        return build(HttpStatus.INTERNAL_SERVER_ERROR, GenericError.LIST_TOO_LARGE.code(),
                "This list has grown too large to return in one response");
    }

    /** A registration matching an existing patient: the error fields plus the match or the candidates. */
    @ExceptionHandler(DuplicatePatientException.class)
    public ResponseEntity<DuplicatePatientResponse> handleDuplicatePatient(DuplicatePatientException ex) {
        DomainError error = ex.error();
        return ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON)
                .body(new DuplicatePatientResponse(OffsetDateTime.now(), error.status().value(),
                        error.status().getReasonPhrase(), error.message(), error.name(), ex.match(),
                        ex.candidates()));
    }

    /** An onboarding whose licence a live clinic holds: the error fields plus {@code existing}. */
    @ExceptionHandler(LicenceTakenException.class)
    public ResponseEntity<LicenceTakenResponse> handleLicenceTaken(LicenceTakenException ex) {
        DomainError error = ex.error();
        return ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON)
                .body(new LicenceTakenResponse(OffsetDateTime.now(), error.status().value(),
                        error.status().getReasonPhrase(), error.message(), error.name(), ex.holder()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex) {
        String constraint = constraintName(ex);
        if (PATIENT_IDENTITY_CONSTRAINTS.contains(constraint)) {
            // Registration serialises per clinic, so this is a backstop: report it as what it is.
            DomainError error = DomainError.PATIENT_EXISTS;
            return build(error.status(), error.name(), error.message());
        }
        log.warn("Data integrity violation [constraint={}]: {}", constraint, describe(ex));
        return build(HttpStatus.CONFLICT, GenericError.CONFLICT.code(), "The request conflicts with existing data");
    }

    /**
     * The caller left before the answer: a closed tab, a lost network. There is nobody to answer and nothing to fix.
     * Taking the response tells Spring that it is dealt with.
     */
    @ExceptionHandler({AsyncRequestNotUsableException.class, ClientAbortException.class})
    public void handleCallerGone(HttpServletResponse response) {
        log.debug("The caller left before the answer");
    }

    // ---- Everything else ------------------------------------------------------

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unhandled exception: {}", describe(ex));
        return build(HttpStatus.INTERNAL_SERVER_ERROR, GenericError.INTERNAL_ERROR.code(), "An unexpected error occurred");
    }

    // ---- Helpers --------------------------------------------------------------

    /**
     * An exception as a log string with no message text: each exception in the
     * cause chain as its class and top stack frames. The messages are left out
     * on purpose; an exception message is the one place a framework or driver
     * quotes the value it rejected, and no masker catches every shape of it.
     */
    private static String describe(Throwable throwable) {
        StringBuilder out = new StringBuilder();
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 5; depth++, current = current.getCause()) {
            if (depth > 0) {
                out.append(" | caused by ");
            }
            out.append(current.getClass().getName());
            StackTraceElement[] frames = current.getStackTrace();
            for (int i = 0; i < Math.min(frames.length, LOGGED_FRAMES); i++) {
                out.append("\n\tat ").append(frames[i]);
            }
        }
        return LogSanitizer.mask(out.toString());
    }

    /** The violated constraint's name (schema metadata, not data), masked, or "unknown". */
    private static String constraintName(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException violation
                    && violation.getConstraintName() != null) {
                return LogSanitizer.mask(violation.getConstraintName());
            }
        }
        return "unknown";
    }

    /** A field name worth echoing, or {@link #UNSAFE_KEY}. */
    private static String safeKey(String field) {
        if (field == null || !SAFE_KEY.matcher(field).matches() || LONG_DIGIT_RUN.matcher(field).find()) {
            return UNSAFE_KEY;
        }
        return field;
    }

    /**
     * The constraint's own message, unless it is missing or contains the rejected
     * value (a message template may interpolate it), in which case a fixed string.
     */
    private static String safeValue(String message, Object rejected) {
        if (message == null || message.isBlank()) {
            return INVALID_VALUE;
        }
        if (rejected != null) {
            String rejectedText = String.valueOf(rejected);
            if (!rejectedText.isBlank() && message.contains(rejectedText)) {
                return INVALID_VALUE;
            }
        }
        return LONG_DIGIT_RUN.matcher(message).find() ? INVALID_VALUE : message;
    }

    private static String snakeCase(String field) {
        if (field == null || field.isEmpty()) {
            return field;
        }
        StringBuilder out = new StringBuilder(field.length() + 4);
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0 && field.charAt(i - 1) != '.') {
                    out.append('_');
                }
                out.append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String lastPathNode(String propertyPath) {
        int lastDot = propertyPath.lastIndexOf('.');
        return lastDot >= 0 ? propertyPath.substring(lastDot + 1) : propertyPath;
    }

    /**
     * No field errors: {@code error} is the reason phrase, {@code code} the machine-readable tag. The type is set
     * because Spring otherwise looks for one the Accept header allows, finds none, and answers 500.
     */
    private static ResponseEntity<ErrorResponse> build(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(status.value(), status.getReasonPhrase(), message, code));
    }

    /**
     * Field errors present: {@code error} carries the same code as {@code code}, so
     * a client reading either field of a field-level failure gets the same value.
     */
    private static ResponseEntity<ErrorResponse> build(HttpStatus status, String code, String message,
                                                       Map<String, String> fieldErrors) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.withCode(status.value(), code, message, code, fieldErrors));
    }
}
