package com.carepath.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.carepath.domain.StaffType;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;

/**
 * Issues and verifies access tokens (AUTH-R23), ported from legacy.
 *
 * <p>HS256 with <strong>one key per realm</strong>, each derived from
 * {@code JWT_SECRET} as {@code HMAC-SHA256(secret, "carepath/jwt/" + realm)}. Every
 * token names its key ({@code kid}), the issuer and its realm's audience, and the
 * parser checks that the key, the {@code subject_type} claim and the audience all
 * agree. Holding one realm's key mints nothing for another.
 *
 * <p>Changes from legacy: a patient token carries only the portal account's id (POR-7); the
 * single {@code role} claim and its fallback are gone (A1 R3), so a staff token
 * without {@code staff_types} or {@code person_id} is invalid.
 */
public class JwtService {

    static final String CLAIM_SUBJECT_TYPE = "subject_type";
    static final String CLAIM_FACILITY_ID = "facility_id";
    static final String CLAIM_PERSON_ID = "person_id";
    static final String CLAIM_STAFF_TYPES = "staff_types";
    static final String CLAIM_CREDENTIAL_VERSION = "credential_version";
    static final String ISSUER = "carepath";

    /** A token realm: its subject type, key id and audience. */
    public enum Realm {
        STAFF("STAFF", "staff-1", "carepath-staff"),
        PLATFORM_ADMIN("PLATFORM_ADMIN", "platform-1", "carepath-platform"),
        PATIENT("PATIENT", "patient-1", "carepath-patient");

        final String subjectType;
        final String keyId;
        final String audience;

        Realm(String subjectType, String keyId, String audience) {
            this.subjectType = subjectType;
            this.keyId = keyId;
            this.audience = audience;
        }

        static Realm byKeyId(String keyId) {
            for (Realm realm : values()) {
                if (realm.keyId.equals(keyId)) {
                    return realm;
                }
            }
            return null;
        }
    }

    private final Map<Realm, SecretKey> keys = new EnumMap<>(Realm.class);
    private final Duration ttl;

    public JwtService(String secret, Duration ttl) {
        if (secret == null) {
            throw new IllegalArgumentException("JWT secret must be configured (carepath.security.jwt.secret)");
        }
        byte[] master = secret.getBytes(StandardCharsets.UTF_8);
        Keys.hmacShaKeyFor(master); // rejects a secret shorter than 256 bits
        for (Realm realm : Realm.values()) {
            keys.put(realm, Keys.hmacShaKeyFor(derive(master, realm)));
        }
        this.ttl = ttl;
    }

    public Duration ttl() {
        return ttl;
    }

    /**
     * A staff token. {@code staffTypes} must already be the person's ACTIVE grants in that clinic, and
     * {@code credentialVersion} the version of the password they signed in with.
     */
    public String issueStaff(long userId, long facilityId, long personId, Set<StaffType> staffTypes,
                             int credentialVersion) {
        if (staffTypes == null || staffTypes.isEmpty()) {
            throw new IllegalArgumentException("A staff token must carry at least one active staff type");
        }
        return base(Realm.STAFF, userId)
                .claim(CLAIM_FACILITY_ID, facilityId)
                .claim(CLAIM_PERSON_ID, personId)
                .claim(CLAIM_STAFF_TYPES, staffTypes.stream().map(Enum::name).sorted().toList())
                .claim(CLAIM_CREDENTIAL_VERSION, credentialVersion)
                .compact();
    }

    public String issuePlatformAdmin(long platformAdminId) {
        return base(Realm.PLATFORM_ADMIN, platformAdminId).compact();
    }

    /** A patient token: the portal account and its credential version, nothing about the person or any clinic. */
    public String issuePatient(long patientAccountId, int credentialVersion) {
        return base(Realm.PATIENT, patientAccountId).claim(CLAIM_CREDENTIAL_VERSION, credentialVersion).compact();
    }

    private io.jsonwebtoken.JwtBuilder base(Realm realm, long subject) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(subject))
                .header().keyId(realm.keyId).and()
                .issuer(ISSUER)
                .audience().add(realm.audience).and()
                .claim(CLAIM_SUBJECT_TYPE, realm.subjectType)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(keys.get(realm), Jwts.SIG.HS256);
    }

    /**
     * Verifies a token and returns its principal.
     *
     * @throws io.jsonwebtoken.JwtException on a bad signature, an unknown key id or
     *                                      an expired token
     * @throws IllegalArgumentException     when the claims disagree with the key's
     *                                      realm or a required claim is missing
     */
    public ParsedToken parse(String token) {
        Realm[] signedFor = new Realm[1];
        Claims claims = Jwts.parser()
                .keyLocator(new LocatorAdapter<Key>() {
                    @Override
                    protected Key locate(JwsHeader header) {
                        Realm realm = Realm.byKeyId(header.getKeyId());
                        if (realm == null) {
                            throw new UnsupportedJwtException("Unknown or missing key id");
                        }
                        signedFor[0] = realm;
                        return keys.get(realm);
                    }
                })
                .requireIssuer(ISSUER)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        Realm realm = signedFor[0];
        if (!realm.subjectType.equals(claims.get(CLAIM_SUBJECT_TYPE, String.class))) {
            throw new IllegalArgumentException("Token realm does not match its key");
        }
        if (claims.getAudience() == null || !claims.getAudience().contains(realm.audience)) {
            throw new IllegalArgumentException("Token audience does not match its realm");
        }
        long subject = Long.parseLong(claims.getSubject());
        return switch (realm) {
            case PLATFORM_ADMIN -> new ParsedToken.Platform(new PlatformAdminPrincipal(subject));
            case PATIENT -> new ParsedToken.Patient(new PatientPrincipal(subject,
                    Math.toIntExact(requiredLong(claims, CLAIM_CREDENTIAL_VERSION))));
            case STAFF -> new ParsedToken.Staff(new AuthenticatedUser(subject,
                    requiredLong(claims, CLAIM_FACILITY_ID), requiredLong(claims, CLAIM_PERSON_ID), staffTypes(claims),
                    Math.toIntExact(requiredLong(claims, CLAIM_CREDENTIAL_VERSION))));
        };
    }

    private static long requiredLong(Claims claims, String name) {
        if (!(claims.get(name) instanceof Number number)) {
            throw new IllegalArgumentException("Token is missing a valid " + name + " claim");
        }
        return number.longValue();
    }

    private static Set<StaffType> staffTypes(Claims claims) {
        if (!(claims.get(CLAIM_STAFF_TYPES) instanceof Collection<?> values) || values.isEmpty()) {
            throw new IllegalArgumentException("Token is missing a valid " + CLAIM_STAFF_TYPES + " claim");
        }
        Set<StaffType> types = new LinkedHashSet<>();
        for (Object value : values) {
            // valueOf throws IllegalArgumentException for an out-of-scope type (D12).
            types.add(StaffType.valueOf(String.valueOf(value)));
        }
        return types;
    }

    private static byte[] derive(byte[] master, Realm realm) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(master, "HmacSHA256"));
            return mac.doFinal(("carepath/jwt/" + realm.name()).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }
}
