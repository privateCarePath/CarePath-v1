package com.carepath.portal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.carepath.security.CarePathSecurityProperties;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;

import org.springframework.stereotype.Component;

/**
 * Encrypts the cursor a patient gets for their access log (PAL-5). {@link KeysetCursor} can be decoded by
 * anyone and holds the log row's id, which counts the whole platform's activity and could hint at which
 * line was a hidden visit. AES-256-GCM, bound to the account, so a cursor serves only the account it was
 * given to. The key is derived from {@code JWT_SECRET} under its own label, as each token realm's key is:
 * changing the secret ends open cursors and access tokens, but not the refresh sessions.
 */
@Component
class PortalCursorCipher {

    private static final String LABEL = "carepath/cursor/portal-access-log";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    /** Seconds, nanoseconds and id: always this long, so the length says nothing either. */
    private static final int PLACE_BYTES = Long.BYTES + Integer.BYTES + Long.BYTES;
    private static final int TOKEN_BYTES = NONCE_BYTES + PLACE_BYTES + TAG_BITS / 8;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    PortalCursorCipher(CarePathSecurityProperties properties) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.getJwt().getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            this.key = new SecretKeySpec(mac.doFinal(LABEL.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }

    String seal(KeysetCursor cursor, long accountId) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        Instant at = cursor.at().toInstant();
        byte[] place = ByteBuffer.allocate(PLACE_BYTES)
                .putLong(at.getEpochSecond()).putInt(at.getNano()).putLong(cursor.id()).array();
        try {
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, nonce, accountId).doFinal(place);
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(ByteBuffer.allocate(TOKEN_BYTES).put(nonce).put(sealed).array());
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("AES-GCM is unavailable", impossible);
        }
    }

    /** The place a token names, or {@code null} for a blank token (the first page). */
    KeysetCursor open(String token, long accountId) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            byte[] raw = Base64.getUrlDecoder().decode(token.strip());
            if (raw.length != TOKEN_BYTES) {
                throw new DomainException(DomainError.INVALID_PAGINATION);
            }
            byte[] nonce = Arrays.copyOf(raw, NONCE_BYTES);
            ByteBuffer place = ByteBuffer.wrap(cipher(Cipher.DECRYPT_MODE, nonce, accountId)
                    .doFinal(raw, NONCE_BYTES, raw.length - NONCE_BYTES));
            Instant at = Instant.ofEpochSecond(place.getLong(), place.getInt());
            return new KeysetCursor(at.atOffset(ZoneOffset.UTC), place.getLong());
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            // Bad base64, or not what this server gave this account.
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
    }

    private Cipher cipher(int mode, byte[] nonce, long accountId) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(ByteBuffer.allocate(Long.BYTES).putLong(accountId).array());
        return cipher;
    }
}
