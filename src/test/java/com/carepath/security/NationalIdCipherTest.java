package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;

/**
 * Unit tests for {@link NationalIdCipher}.
 *
 * <p>The test that matters most here is {@link CopiedCiphertext}: the AAD binding is
 * the difference between a clinician being shown the wrong person's national ID and
 * being shown an error, and nothing else in the system enforces it.
 */
class NationalIdCipherTest {

    private static final String KEY = "test-only-national-id-encryption-key";
    private static final String NATIONAL_ID = "29805121234567";

    private final NationalIdCipher cipher = new NationalIdCipher(KEY);

    @Nested
    @DisplayName("Round trip")
    class RoundTrip {

        @Test
        void encryptsAndDecryptsBackToTheSameNumber() {
            byte[] stored = cipher.encrypt(NATIONAL_ID, 42L);

            assertThat(cipher.revealForVerification(stored, 42L)).isEqualTo(NATIONAL_ID);
        }

        @Test
        void ciphertextNeverContainsThePlaintext() {
            byte[] stored = cipher.encrypt(NATIONAL_ID, 42L);

            assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain(NATIONAL_ID);
        }

        @Test
        void sameNumberEncryptsDifferentlyEachTime() {
            // A fresh IV per call: two people with the same number, or one row
            // rewritten, must not produce equal ciphertexts — equal ciphertexts would
            // let anyone with read access find people who share a number.
            byte[] first = cipher.encrypt(NATIONAL_ID, 42L);
            byte[] second = cipher.encrypt(NATIONAL_ID, 42L);

            assertThat(first).isNotEqualTo(second);
            assertThat(cipher.revealForVerification(first, 42L))
                    .isEqualTo(cipher.revealForVerification(second, 42L));
        }

        @Test
        void storesTheVersionedEnvelope() {
            String envelope = new String(cipher.encrypt(NATIONAL_ID, 42L), StandardCharsets.UTF_8);

            // v1:<base64 iv>:<base64 ciphertext> — the prefix is what lets a later
            // rotation land a v2 writer beside a reader that still understands v1.
            assertThat(envelope).startsWith("v1:");
            assertThat(envelope.split(":")).hasSize(3);
        }

        @Test
        void trimsBeforeEncrypting() {
            byte[] stored = cipher.encrypt("  " + NATIONAL_ID + "  ", 42L);

            assertThat(cipher.revealForVerification(stored, 42L)).isEqualTo(NATIONAL_ID);
        }
    }

    @Nested
    @DisplayName("A ciphertext moved to another person's row")
    class CopiedCiphertext {

        @Test
        void failsToDecryptRatherThanReturningTheWrongPersonsNumber() {
            byte[] storedForAlice = cipher.encrypt(NATIONAL_ID, 42L);

            // The same bytes, read back against a different person id — exactly what a
            // copy between rows looks like. GCM authenticates person_id as AAD, so the
            // tag check fails and nothing is returned.
            assertThatThrownBy(() -> cipher.revealForVerification(storedForAlice, 99L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not authenticate against this person");
        }

        @Test
        void theFailureNeverQuotesTheNumber() {
            byte[] storedForAlice = cipher.encrypt(NATIONAL_ID, 42L);

            assertThatThrownBy(() -> cipher.revealForVerification(storedForAlice, 99L))
                    .satisfies(e -> assertThat(describe(e)).doesNotContain(NATIONAL_ID));
        }
    }

    @Nested
    @DisplayName("Malformed and foreign input")
    class Malformed {

        @Test
        void rejectsAnUnknownEnvelopeVersion() {
            byte[] fromTheFuture = "v9:AAAA:BBBB".getBytes(StandardCharsets.UTF_8);

            assertThatThrownBy(() -> cipher.revealForVerification(fromTheFuture, 42L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Unsupported national ID ciphertext version");
        }

        @Test
        void rejectsAnEnvelopeWithoutThreeParts() {
            byte[] truncated = "v1:AAAA".getBytes(StandardCharsets.UTF_8);

            assertThatThrownBy(() -> cipher.revealForVerification(truncated, 42L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Malformed");
        }

        @Test
        void rejectsNullAndEmptyCiphertext() {
            assertThatThrownBy(() -> cipher.revealForVerification(null, 42L))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> cipher.revealForVerification(new byte[0], 42L))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        void aDifferentKeyCannotRead() {
            byte[] stored = cipher.encrypt(NATIONAL_ID, 42L);
            NationalIdCipher other = new NationalIdCipher("a-completely-different-key");

            assertThatThrownBy(() -> other.revealForVerification(stored, 42L))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        void refusesToEncryptABlankNumber() {
            assertThatThrownBy(() -> cipher.encrypt("   ", 42L))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void refusesToBuildWithoutAKey() {
            assertThatThrownBy(() -> new NationalIdCipher(""))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("national-id-encryption-key");
        }
    }

    /** The full text a logger or a stack trace would render for this throwable. */
    private static String describe(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable current = e; current != null; current = current.getCause()) {
            text.append(current).append('\n');
        }
        return text.toString();
    }
}
