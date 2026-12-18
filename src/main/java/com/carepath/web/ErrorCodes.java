package com.carepath.web;

import com.carepath.service.GenericError;
import org.springframework.http.HttpStatus;

/**
 * The one table that turns an HTTP status into a machine-readable code and a
 * fixed message, for errors that carry nothing but a status: the container's
 * {@code /error} fallback and {@code ResponseStatusException}. Nothing here takes
 * input from the request.
 */
final class ErrorCodes {

    /** Fail-closed rate limiting (store unreachable): shared by the advice and the container fallback. */
    static final String RATE_LIMIT_UNAVAILABLE_MESSAGE = "The service is temporarily unavailable; please try again shortly";

    private ErrorCodes() {
    }

    static String codeFor(int status) {
        return errorFor(status).code();
    }

    private static GenericError errorFor(int status) {
        return switch (status) {
            case 400 -> GenericError.MALFORMED_REQUEST;
            case 401 -> GenericError.UNAUTHORIZED;
            case 403 -> GenericError.FORBIDDEN;
            case 404 -> GenericError.NOT_FOUND;
            case 405 -> GenericError.METHOD_NOT_ALLOWED;
            case 406 -> GenericError.NOT_ACCEPTABLE;
            case 409 -> GenericError.CONFLICT;
            case 415 -> GenericError.UNSUPPORTED_MEDIA_TYPE;
            case 429 -> GenericError.RATE_LIMITED;
            case 503 -> GenericError.SERVICE_UNAVAILABLE;
            default -> status >= 400 && status < 500 ? GenericError.MALFORMED_REQUEST : GenericError.INTERNAL_ERROR;
        };
    }

    static String messageFor(int status) {
        return switch (errorFor(status)) {
            case MALFORMED_REQUEST -> "The request could not be processed";
            case UNAUTHORIZED -> "Authentication is required";
            case FORBIDDEN -> "You do not have permission to perform this action";
            case NOT_FOUND -> "No such endpoint";
            case METHOD_NOT_ALLOWED -> "This resource does not support that HTTP method";
            case NOT_ACCEPTABLE -> "The requested response format is not supported";
            case CONFLICT -> "The request conflicts with existing data";
            case UNSUPPORTED_MEDIA_TYPE -> "Unsupported content type for this endpoint";
            case RATE_LIMITED -> "Too many requests; please slow down and try again shortly";
            case SERVICE_UNAVAILABLE -> "The service is temporarily unavailable; please try again shortly";
            default -> "An unexpected error occurred";
        };
    }

    /** The status as a known {@link HttpStatus}, or 500 for anything else. */
    static HttpStatus statusOrInternal(int status) {
        HttpStatus resolved = HttpStatus.resolve(status);
        return resolved != null && status >= 400 ? resolved : HttpStatus.INTERNAL_SERVER_ERROR;
    }
}
