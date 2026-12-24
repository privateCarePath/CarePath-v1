package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;

import com.carepath.security.CarePathSecurityProperties;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;

import org.junit.jupiter.api.Test;

/** The patient's cursor says where to go on, and tells the patient nothing. */
class PortalCursorCipherTest {

    private static final KeysetCursor CURSOR =
            new KeysetCursor(OffsetDateTime.parse("2026-11-01T08:00:00.123456Z"), 42L);

    private final PortalCursorCipher cipher = cipher("a-test-secret-of-at-least-32-bytes!!");

    @Test
    void roundTrip_keepsThePlaceExactly() {
        assertThat(cipher.open(cipher.seal(CURSOR, 9), 9)).isEqualTo(CURSOR);
        assertThat(cipher.seal(CURSOR, 9)).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void blank_isTheFirstPage() {
        assertThat(cipher.open(null, 9)).isNull();
        assertThat(cipher.open(" ", 9)).isNull();
    }

    /** Neither equal places nor a longer row id can be told from the outside. */
    @Test
    void theSamePlaceNeverLooksTheSame_andTheLengthSaysNothing() {
        String token = cipher.seal(CURSOR, 9);
        assertThat(cipher.seal(CURSOR, 9)).isNotEqualTo(token);
        assertThat(cipher.seal(new KeysetCursor(CURSOR.at(), 9_000_000_000_000L), 9)).hasSameSizeAs(token);
    }

    @Test
    void theIdAndTheTime_canNotBeReadFromTheToken() {
        long id = 0x1122334455667788L;
        String raw = text(Base64.getUrlDecoder().decode(cipher.seal(new KeysetCursor(CURSOR.at(), id), 9)));
        assertThat(raw).doesNotContain(text(ByteBuffer.allocate(Long.BYTES).putLong(id).array()),
                text(ByteBuffer.allocate(Long.BYTES).putLong(CURSOR.at().toEpochSecond()).array()));
    }

    @Test
    void whatThisServerDidNotGiveThisAccount_isInvalidPagination() {
        String token = cipher.seal(CURSOR, 9);
        byte[] changed = Base64.getUrlDecoder().decode(token);
        changed[changed.length - 1] ^= 1;
        refused(token, 10);
        refused(cipher("another-secret-of-at-least-32-bytes!").seal(CURSOR, 9), 9);
        refused(Base64.getUrlEncoder().withoutPadding().encodeToString(changed), 9);
        refused(CURSOR.encode(), 9);
        refused("***", 9);
        refused("AAAA", 9);
    }

    private void refused(String token, long accountId) {
        assertThatThrownBy(() -> cipher.open(token, accountId))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.error()).isEqualTo(DomainError.INVALID_PAGINATION));
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static PortalCursorCipher cipher(String secret) {
        CarePathSecurityProperties properties = new CarePathSecurityProperties();
        properties.getJwt().setSecret(secret);
        return new PortalCursorCipher(properties);
    }
}
