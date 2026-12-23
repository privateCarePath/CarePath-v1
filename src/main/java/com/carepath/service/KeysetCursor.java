package com.carepath.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

/**
 * Opaque keyset cursor over rows ordered by a time and then {@code id}, newest first (the
 * access log, patients' reports, files that wait for an ID): the position of the last row shown. Encoded as base64url of
 * {@code v1:<epochSecond>:<nanoOfSecond>:<id>}, which keeps Postgres's microseconds
 * exactly. A token that does not decode is {@code INVALID_PAGINATION}, never a 500.
 */
public record KeysetCursor(OffsetDateTime at, long id) {

    /** Before every row, so the first page is the page after it. */
    public static final KeysetCursor START =
            new KeysetCursor(OffsetDateTime.of(9999, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC), Long.MAX_VALUE);

    private static final String VERSION = "v1";
    /** The year 9999: far past any row, and still a date Postgres holds. */
    private static final long MAX_SECONDS = 253_370_764_800L;

    public String encode() {
        Instant instant = at.toInstant();
        String raw = VERSION + ":" + instant.getEpochSecond() + ":" + instant.getNano() + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** The cursor a token names, or {@code null} for a blank token (the first page). */
    public static KeysetCursor decode(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token.strip()), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", -1);
            if (parts.length != 4 || !VERSION.equals(parts[0])) {
                throw invalid();
            }
            long seconds = Long.parseLong(parts[1]);
            long nanos = Long.parseLong(parts[2]);
            long id = Long.parseLong(parts[3]);
            if (seconds < 0 || seconds > MAX_SECONDS || nanos < 0 || nanos > 999_999_999 || id <= 0) {
                throw invalid();
            }
            return new KeysetCursor(
                    OffsetDateTime.ofInstant(Instant.ofEpochSecond(seconds, nanos), ZoneOffset.UTC), id);
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            // NumberFormatException and bad base64 are both IllegalArgumentException.
            throw invalid();
        }
    }

    private static DomainException invalid() {
        return new DomainException(DomainError.INVALID_PAGINATION);
    }
}
