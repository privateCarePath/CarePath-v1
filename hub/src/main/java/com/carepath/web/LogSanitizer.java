package com.carepath.web;

import com.carepath.logging.PhiMasker;

/**
 * Scrubs strings before they reach the application log at the explicit call
 * sites in {@link GlobalExceptionHandler}, where a value from outside our
 * control (a driver message, a framework message) could otherwise be echoed.
 *
 * <p>It delegates to {@link PhiMasker}, the single masking implementation.
 */
public final class LogSanitizer {

    private LogSanitizer() {
    }

    /** @return {@code value} with personal and clinical data replaced by a redaction marker. */
    public static String mask(String value) {
        return PhiMasker.mask(value);
    }
}
