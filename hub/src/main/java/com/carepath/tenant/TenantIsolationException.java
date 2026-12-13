package com.carepath.tenant;

/**
 * Thrown when an operation would breach tenant isolation — for example an
 * attempt to persist a tenant-scoped row with no facility in
 * {@link TenantContext}, or to move an existing row from one facility to
 * another. It signals a programming or security error, never an expected
 * business condition, so it is unchecked and should never be caught to "recover".
 */
public class TenantIsolationException extends RuntimeException {

    public TenantIsolationException(String message) {
        super(message);
    }
}
