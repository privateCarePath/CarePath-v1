package com.carepath.service;

import java.time.Duration;

/** Too many failed sign-ins for one identity (AUTH-R6). Mapped to 429 ACCOUNT_LOCKED with Retry-After. */
public class AccountLockedException extends RuntimeException {

    private final Duration retryAfter;

    public AccountLockedException(Duration retryAfter) {
        super("ACCOUNT_LOCKED");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
