package com.carepath.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

import jakarta.servlet.http.HttpServletRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Builds rate-limit bucket keys.
 *
 * <p>An account key is the lowercase hex HMAC-SHA256, keyed with
 * {@code RATE_LIMIT_KEY_SECRET}, of {@code realm + ":" + identifier}. So Redis
 * never holds a login name or e-mail in plaintext, the same identifier in two
 * realms does not share a bucket, and without the secret a key cannot be matched
 * back to an identifier.
 *
 * <p><b>A national ID is never a rate-limit key.</b> Identifiers here are login
 * names or e-mail addresses (already normalised by the caller). Hashing a
 * national ID does not make it acceptable: the project rule is that it appears in
 * no log, error or rate-limit key, so callers must not pass one at all.
 */
public class RateLimitKeys {

    /** The three authentication realms; they never share a bucket. */
    public enum Realm {
        STAFF, PATIENT, PLATFORM
    }

    private static final String HMAC = "HmacSHA256";

    private final SecretKeySpec secret;
    private final ClientAddressResolver clientAddresses;

    public RateLimitKeys(String keySecret, ClientAddressResolver clientAddresses) {
        if (keySecret == null || keySecret.isBlank()) {
            throw new IllegalArgumentException("The rate-limit key secret is required");
        }
        this.secret = new SecretKeySpec(keySecret.getBytes(StandardCharsets.UTF_8), HMAC);
        this.clientAddresses = clientAddresses;
    }

    /**
     * The key for a per-account bucket.
     *
     * @param normalizedIdentifier the caller-normalised login name or e-mail; never a national ID
     * @throws IllegalArgumentException for a null realm or a null or blank identifier
     */
    public String account(Realm realm, String normalizedIdentifier) {
        if (realm == null) {
            throw new IllegalArgumentException("realm is required");
        }
        if (normalizedIdentifier == null || normalizedIdentifier.isBlank()) {
            throw new IllegalArgumentException("identifier is required");
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(secret);
            byte[] digest = mac.doFinal((realm.name() + ":" + normalizedIdentifier).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            // HmacSHA256 is mandatory in every JRE; this is not reachable.
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    /** The key for a per-IP bucket: an address the client cannot choose. */
    public String ip(HttpServletRequest request) {
        return clientAddresses.clientAddress(request);
    }
}
