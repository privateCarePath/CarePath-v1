package com.carepath.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Reversible encryption of a national ID, for the one purpose that a hash cannot
 * serve: showing a clinician the number on the card in front of them.
 *
 * <h2>Why this exists alongside {@link NationalIdHasher}</h2>
 * The hash is one-way by design and answers exactly one question — "is this the
 * same person?" — which is all that lookup, duplicate detection and identity
 * resolution need. It cannot answer "what is this patient's number?". A
 * receptionist verifying a patient against their ID card has a legitimate need
 * to see it, so {@code person.national_id_enc} (V2) holds an encrypted copy; this
 * class is the only thing that reads or writes it. Ported unchanged from legacy
 * in A1; its first caller arrives in A4.
 *
 * <h2>Construction</h2>
 * AES-256-GCM. The key comes from the environment only — never the database,
 * never a committed file — and is registered as a required secret, so an
 * environment without it refuses to start rather than falling back to a default.
 * A fresh 96-bit IV is drawn per row, so two people with the same number, or one
 * person re-encrypted, never produce the same ciphertext.
 *
 * <h2>person_id as additional authenticated data</h2>
 * The person's id is bound into the GCM tag as AAD. A ciphertext copied from one
 * person's row into another's therefore <em>fails to decrypt</em> rather than
 * decrypting to the wrong person's national ID. That is the difference between a
 * loud error and a clinician being shown someone else's identity document number
 * with no indication anything is wrong, which is the failure this guards against.
 *
 * <h2>Stored format</h2>
 * {@code v1:<base64 iv>:<base64 ciphertext>}, UTF-8, in a {@code BYTEA}. The
 * version prefix is what makes key rotation possible later without a schema
 * change: a {@code v2} writer can land alongside a reader that still understands
 * {@code v1}, and rows migrate as they are rewritten. Nothing today writes
 * anything but {@code v1}.
 */
@Component
public class NationalIdCipher {

    /** GCM standard nonce length. 96 bits is the size the mode is specified for. */
    private static final int GCM_IV_BYTES = 12;

    /** Full-length GCM tag. */
    private static final int GCM_TAG_BITS = 128;

    /** The only envelope version this class writes. */
    private static final String VERSION_1 = "v1";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    @Autowired
    public NationalIdCipher(CarePathSecurityProperties properties) {
        this(properties.getNationalIdEncryptionKey());
    }

    /** Direct-key constructor, for tests. */
    public NationalIdCipher(String encryptionKey) {
        if (encryptionKey == null || encryptionKey.isBlank()) {
            throw new IllegalStateException(
                    "National ID encryption key must be configured "
                            + "(carepath.security.national-id-encryption-key)");
        }
        // SHA-256 of the configured secret gives the 32 bytes AES-256 needs from a
        // key of any length.
        this.key = new SecretKeySpec(sha256(encryptionKey), "AES");
    }

    /**
     * Encrypts a national ID for storage against a person.
     *
     * @param nationalId the plaintext number
     * @param personId   the person this number belongs to; bound into the tag as
     *                   AAD, so the result is only ever decryptable against this
     *                   same person
     * @return the {@code v1:iv:ciphertext} envelope, UTF-8 encoded
     */
    public byte[] encrypt(String nationalId, long personId) {
        if (nationalId == null || nationalId.isBlank()) {
            throw new IllegalArgumentException("Cannot encrypt a blank national ID");
        }
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad(personId));
            byte[] ciphertext = cipher.doFinal(nationalId.trim().getBytes(StandardCharsets.UTF_8));

            Base64.Encoder encoder = Base64.getEncoder();
            String envelope = VERSION_1 + ":" + encoder.encodeToString(iv) + ":"
                    + encoder.encodeToString(ciphertext);
            return envelope.getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            // The message and cause never carry the plaintext — an encryption failure
            // logged with its input would defeat the point of encrypting it.
            throw new IllegalStateException(
                    "Failed to encrypt a national ID for person " + personId, sanitise(e));
        }
    }

    /**
     * THE ONLY DECRYPT PATH IN THIS SYSTEM.
     *
     * <p>Nothing else may decrypt a national ID. Specifically: no repository, no
     * entity, no DTO mapper, and no {@code toString()} may call this method. Every
     * one of those is invoked incidentally — by a logger, by a debugger, by
     * Jackson, by a stack trace — and a decrypt on an incidental path is a national
     * ID in a log file. The callers are the two reveal endpoints and nothing else;
     * both audit the call before returning, and both are rate limited.
     *
     * <p>Named for what it is for rather than what it does, so that a call site
     * reads as a deliberate act ("reveal for verification") rather than a
     * convenience ("get the national id").
     *
     * @param stored   the {@code v1:iv:ciphertext} envelope as stored
     * @param personId the person the ciphertext is stored against; must match the
     *                 AAD it was encrypted under
     * @return the plaintext national ID
     * @throws IllegalStateException if the envelope is malformed, the version is
     *                               unknown, or the tag does not verify — which is
     *                               what happens when a ciphertext has been moved
     *                               to a different person's row
     */
    public String revealForVerification(byte[] stored, long personId) {
        if (stored == null || stored.length == 0) {
            throw new IllegalStateException("No stored national ID ciphertext for person " + personId);
        }

        String envelope = new String(stored, StandardCharsets.UTF_8);
        String[] parts = envelope.split(":", 3);
        if (parts.length != 3) {
            throw new IllegalStateException(
                    "Malformed national ID ciphertext for person " + personId);
        }
        if (!VERSION_1.equals(parts[0])) {
            throw new IllegalStateException(
                    "Unsupported national ID ciphertext version '" + parts[0] + "' for person " + personId);
        }

        try {
            Base64.Decoder decoder = Base64.getDecoder();
            byte[] iv = decoder.decode(parts[1]);
            byte[] ciphertext = decoder.decode(parts[2]);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad(personId));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // A tag failure here is the AAD guard doing its job: the ciphertext does
            // not belong to this person. Reported without the cause's message, which
            // on some providers echoes buffer contents.
            throw new IllegalStateException(
                    "Failed to decrypt the national ID for person " + personId
                            + " — the ciphertext does not authenticate against this person",
                    sanitise(e));
        }
    }

    /**
     * The additional authenticated data: the person's id, decimal, UTF-8. Not
     * secret — AAD never is — but authenticated, which is the property that makes a
     * copied ciphertext fail instead of silently resolving to the wrong human.
     */
    private static byte[] aad(long personId) {
        return Long.toString(personId).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Strips a cryptographic exception down to its type before it is attached as a
     * cause. Provider exception messages have been known to include fragments of
     * the buffer they failed on, and this class's whole job is to keep that buffer
     * out of anything that gets written down.
     */
    private static Exception sanitise(Exception e) {
        return new IllegalStateException(e.getClass().getName());
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
