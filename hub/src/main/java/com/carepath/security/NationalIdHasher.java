package com.carepath.security;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Hashes a national ID for {@code person.national_id_hash}, the identity key.
 *
 * <p>The plaintext national ID is <strong>never</strong> persisted. Instead we
 * store {@code HMAC-SHA256(key = pepper, message = trim(nationalId))}, lowercase
 * hex. The pepper is a server-side secret from configuration
 * ({@code NATIONAL_ID_PEPPER}, at least 32 characters, never committed); its UTF-8
 * bytes are the HMAC key. A national ID is low-entropy and structured, so an
 * unkeyed hash would be trivially reversible from a database leak; the key, which
 * is not in the database, is what defeats that offline attack.
 *
 * <p><strong>D9:</strong> legacy stored {@code SHA-256(pepper || id)}. A keyed MAC
 * is the construction built for this job, and with no data yet the switch costs
 * nothing. {@code NationalIdHasherTest.isHmacNotLegacySha256} keeps it from
 * being reverted.
 */
@Component
public class NationalIdHasher {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public NationalIdHasher(CarePathSecurityProperties properties) {
        String pepper = properties.getNationalIdPepper();
        if (pepper == null || pepper.isBlank()) {
            throw new IllegalStateException(
                    "National ID pepper must be configured (carepath.security.national-id-pepper)");
        }
        this.key = new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /**
     * @return the lowercase-hex HMAC-SHA256 of the national ID (64 chars), after
     *         trimming surrounding whitespace
     */
    public String hash(String nationalId) {
        if (nationalId == null) {
            throw new IllegalArgumentException("nationalId must not be null");
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(nationalId.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            // Never attach the input: the message must not carry a national ID.
            throw new IllegalStateException("HMAC-SHA256 is unavailable: " + e.getClass().getName());
        }
    }
}
