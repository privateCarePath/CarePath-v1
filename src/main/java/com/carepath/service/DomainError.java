package com.carepath.service;

import org.springframework.http.HttpStatus;

/**
 * The fixed outcomes a service can refuse with. Each has a status, a stable
 * code, and a constant message: nothing request-derived ever reaches the
 * response (D7).
 *
 * <p>Cross-facility lookups answer with the plain NOT_FOUND variants, never a
 * 403, so a caller cannot learn that a row exists in another facility (TEN-R4,
 * TEN-R8).
 */
public enum DomainError {

    FACILITY_NOT_FOUND(HttpStatus.NOT_FOUND, "No such facility"),
    /** The facility was not in a state this decision may leave (STF-R11), including the loser of a race. */
    FACILITY_STATE_CHANGED(HttpStatus.CONFLICT,
            "The facility is no longer in a state this decision applies to; reload and try again"),
    STAFF_ROLE_NOT_FOUND(HttpStatus.NOT_FOUND, "No such staff role"),
    STAFF_ROLE_NOT_ACTIVE(HttpStatus.CONFLICT, "This staff role is not active"),
    LAST_ADMIN(HttpStatus.CONFLICT, "A clinic must keep at least one active administrator"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "No such user"),
    /** One answer for unknown email, wrong password, inactive credential and no ACTIVE grant (AUTH-R9, R11). */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid email or password"),
    /** Same message for PENDING, REJECTED and SUSPENDED (AUTH-R10). */
    FACILITY_NOT_VERIFIED(HttpStatus.FORBIDDEN,
            "This facility has not yet been verified. Please wait for review to complete before signing in."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid or expired refresh token");

    private final HttpStatus status;
    private final String message;

    DomainError(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
