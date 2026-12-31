package com.carepath.share;

import java.util.Locale;

import org.springframework.core.env.Environment;

/**
 * Whether patients can share their record ({@code RECORD_SHARING}, SHR-12). Off unless somebody turned it on:
 * no real patient uses it before a lawyer has approved the consent text.
 */
public enum RecordSharing {

    /** None of its addresses exist. */
    OFF,
    /** It works, and the screens say that it is for made-up data only. */
    TRIAL,
    ON;

    static final String PROPERTY = "carepath.record-sharing";

    static RecordSharing of(Environment environment) {
        String value = environment.getProperty(PROPERTY, "").strip().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "", "off" -> OFF;
            case "trial" -> TRIAL;
            case "on" -> ON;
            default -> throw new IllegalStateException("RECORD_SHARING must be off, trial or on");
        };
    }

    public boolean isOff() {
        return this == OFF;
    }

    public boolean isTrial() {
        return this == TRIAL;
    }
}
