package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The single, structured error shape returned for every failure — validation,
 * auth, or unexpected. It never carries a stack trace or any internal detail; a
 * 500 says only that something went wrong, with the specifics logged server-side.
 *
 * <p>{@code fieldErrors} is present only for validation failures and is omitted
 * from the JSON otherwise (see {@code @JsonInclude}). {@code code} is an optional
 * machine-readable tag some failures carry so the client can react to a specific
 * case — e.g. a patient lookup miss returns {@code PATIENT_NOT_FOUND}, which the
 * UI turns into a "register new patient" prompt — rather than parsing prose.
 *
 * <p>In A0 {@code code} is always set (D7), and {@code message} is a fixed server
 * string that never contains submitted input.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        OffsetDateTime timestamp,
        int status,
        String error,
        String message,
        String code,
        Map<String, String> fieldErrors) {

    public static ErrorResponse of(int status, String error, String message) {
        return new ErrorResponse(OffsetDateTime.now(), status, error, message, null, null);
    }

    public static ErrorResponse of(int status, String error, String message,
                                   Map<String, String> fieldErrors) {
        return new ErrorResponse(OffsetDateTime.now(), status, error, message, null, fieldErrors);
    }

    /** An error carrying a machine-readable {@code code} the client can branch on. */
    public static ErrorResponse withCode(int status, String error, String message, String code) {
        return new ErrorResponse(OffsetDateTime.now(), status, error, message, code, null);
    }

    /** An error carrying both a machine-readable {@code code} and per-field details. */
    public static ErrorResponse withCode(int status, String error, String message, String code,
                                         Map<String, String> fieldErrors) {
        return new ErrorResponse(OffsetDateTime.now(), status, error, message, code, fieldErrors);
    }
}
