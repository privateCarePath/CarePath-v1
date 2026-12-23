package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class KeysetCursorTest {

    @Test
    void roundTrip_keepsMicroseconds() {
        KeysetCursor cursor = new KeysetCursor(OffsetDateTime.parse("2026-11-01T08:00:00.123456Z"), 42L);
        assertThat(KeysetCursor.decode(cursor.encode())).isEqualTo(cursor);
    }

    @Test
    void blank_isTheFirstPage() {
        assertThat(KeysetCursor.decode(null)).isNull();
        assertThat(KeysetCursor.decode(" ")).isNull();
    }

    @Test
    void garbage_isInvalidPagination() {
        for (String token : new String[] {"***", encode("v2:1:2"), encode("v1:x:2"), encode("v1:1"),
                encode("v1:1:-5:3"), encode("v1:1:2:3:4"),
                encode("v1:1:1000000000:3"), encode("v1:1:2:0")}) {
            assertThatThrownBy(() -> KeysetCursor.decode(token))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).error())
                    .isEqualTo(DomainError.INVALID_PAGINATION);
        }
    }

    /** Postgres refuses such a date, which would answer 500. */
    @Test
    void aDateTheDatabaseCannotHold_isInvalidPagination() {
        for (String token : new String[] {encode("v1:10000000000000:0:1"), encode("v1:-1:0:1")}) {
            assertThatThrownBy(() -> KeysetCursor.decode(token))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).error())
                    .isEqualTo(DomainError.INVALID_PAGINATION);
        }
    }

    @Test
    void encoded_isOpaqueAndUrlSafe() {
        String token = new KeysetCursor(OffsetDateTime.parse("2026-11-01T08:00:00Z"), 7L).encode();
        assertThat(token).matches("[A-Za-z0-9_-]+");
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
