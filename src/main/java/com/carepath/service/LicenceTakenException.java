package com.carepath.service;

/**
 * Onboarding refused because a live clinic (PENDING, VERIFIED or SUSPENDED) already
 * holds the licence number: {@code 409 FACILITY_LICENSE_EXISTS}, naming that clinic so
 * the operator can open it. Platform realm only.
 */
public class LicenceTakenException extends RuntimeException {

    /** The clinic that holds the licence. */
    public record Holder(long id, String name, String status) {
    }

    private final transient Holder holder;

    public LicenceTakenException(Holder holder) {
        super(DomainError.FACILITY_LICENSE_EXISTS.name());
        this.holder = holder;
    }

    public DomainError error() {
        return DomainError.FACILITY_LICENSE_EXISTS;
    }

    public Holder holder() {
        return holder;
    }
}
