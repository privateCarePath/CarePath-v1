package com.carepath.audit;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

import com.carepath.service.DomainError;
import com.carepath.service.DomainException;

/**
 * Opaque keyset cursor over an access log ordered by {@code ("timestamp", id)} newest
 * first: the position of the last row shown. Encoded as base64url of
 * {@code v1:<epochSecond>:<nanoOfSecond>:<id>}, which keeps Postgres's microseconds
 * exactly. A token that does not decode is {@code INVALID_PAGINATION}, never a 500.
 */
public record AccessLogCursor(OffsetDateTime at, long id) {

    private static final String VERSION = "v1";

    public String encode() {
        Instant instant = at.toInstant();
        String raw = VERSION + ":" + instant.getEpochSecond() + ":" + instant.getNano() + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** The cursor a token names, or {@code null} for a blank token (the first page). */
    public static AccessLogCursor decode(String token) {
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
            if (nanos < 0 || nanos > 999_999_999 || id <= 0) {
                throw invalid();
            }
            return new AccessLogCursor(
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
