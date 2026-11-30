package com.carepath.service;

/** A refusal with a fixed {@link DomainError}; the handler maps it to status, code and message. */
public class DomainException extends RuntimeException {

    private final DomainError error;

    public DomainException(DomainError error) {
        super(error.name());
        this.error = error;
    }

    public DomainError error() {
        return error;
    }
}
