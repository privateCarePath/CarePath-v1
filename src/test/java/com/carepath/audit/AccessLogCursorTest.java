package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;

import com.carepath.service.DomainError;
import com.carepath.service.DomainException;

import org.junit.jupiter.api.Test;

class AccessLogCursorTest {

    @Test
    void roundTrip_keepsMicroseconds() {
        AccessLogCursor cursor = new AccessLogCursor(OffsetDateTime.parse("2026-11-01T08:00:00.123456Z"), 42L);
        assertThat(AccessLogCursor.decode(cursor.encode())).isEqualTo(cursor);
    }

    @Test
    void blank_isTheFirstPage() {
        assertThat(AccessLogCursor.decode(null)).isNull();
        assertThat(AccessLogCursor.decode(" ")).isNull();
    }

    @Test
    void garbage_isInvalidPagination() {
        for (String token : new String[] {"***", encode("v2:1:2"), encode("v1:x:2"), encode("v1:1"),
                encode("v1:1:-5:3"), encode("v1:1:2:3:4"),
                encode("v1:1:1000000000:3"), encode("v1:1:2:0")}) {
            assertThatThrownBy(() -> AccessLogCursor.decode(token))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).error())
                    .isEqualTo(DomainError.INVALID_PAGINATION);
        }
    }

    @Test
    void encoded_isOpaqueAndUrlSafe() {
        String token = new AccessLogCursor(OffsetDateTime.parse("2026-11-01T08:00:00Z"), 7L).encode();
        assertThat(token).matches("[A-Za-z0-9_-]+");
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
