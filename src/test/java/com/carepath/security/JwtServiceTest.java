package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;

import com.carepath.domain.StaffType;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.WeakKeyException;
import org.junit.jupiter.api.Test;

/** Ported from legacy: staff and platform realms (D16), no legacy single-role claim (A1 R3). */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-that-is-at-least-32-bytes-long!!";
    private final JwtService jwtService = new JwtService(SECRET, Duration.ofHours(1));

    private String staffToken() {
        return jwtService.issueStaff(42L, 7L, 9L, Set.of(StaffType.ADMIN, StaffType.DOCTOR), 3);
    }

    @Test
    void issueThenParseRoundTripsAllClaims() {
        ParsedToken parsed = jwtService.parse(staffToken());

        assertThat(parsed).isInstanceOf(ParsedToken.Staff.class);
        AuthenticatedUser user = ((ParsedToken.Staff) parsed).user();
        assertThat(user.userId()).isEqualTo(42L);
        assertThat(user.facilityId()).isEqualTo(7L);
        assertThat(user.personId()).isEqualTo(9L);
        assertThat(user.staffTypes()).containsExactlyInAnyOrder(StaffType.ADMIN, StaffType.DOCTOR);
    }

    /** STP-8: the token names the password it was given for. */
    @Test
    void staffToken_carriesTheCredentialVersion() {
        assertThat(((ParsedToken.Staff) jwtService.parse(staffToken())).user().credentialVersion()).isEqualTo(3);
    }

    /** A token from before STP-8 is refused; the screens renew it once and go on. */
    @Test
    void staffTokenWithoutACredentialVersion_isInvalid() {
        String token = staffClaims(Jwts.builder().header().keyId("staff-1").and())
                .signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtService.parse(token)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("credential_version");
    }

    @Test
    void platformTokenRoundTrips() {
        ParsedToken parsed = jwtService.parse(jwtService.issuePlatformAdmin(3L));

        assertThat(parsed).isEqualTo(new ParsedToken.Platform(new PlatformAdminPrincipal(3L)));
    }

    @Test
    void aPatientToken_parsesToItsAccount() {
        String token = jwtService.issuePatient(5L, 2);

        assertThat(jwtService.parse(token)).isEqualTo(new ParsedToken.Patient(new PatientPrincipal(5L, 2)));
        assertThat(header(token)).contains("\"kid\":\"patient-1\"");
        assertThat(payload(token)).contains("carepath-patient").contains("\"subject_type\":\"PATIENT\"");
        assertThat(new PatientPrincipal(5L, 2).authorities()).containsExactly("ROLE_PATIENT");
    }

    @Test
    void aPatientToken_signedWithTheStaffKey_isRefused() {
        var claims = Jwts.builder().header().keyId("patient-1").and()
                .issuer("carepath").audience().add("carepath-patient").and()
                .subject("5").claim("subject_type", "PATIENT")
                .expiration(Date.from(Instant.now().plusSeconds(600)));
        String wrongKey = claims.signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256).compact();
        assertThatThrownBy(() -> jwtService.parse(wrongKey)).isInstanceOf(JwtException.class);

        String staffKeyId = claims.header().keyId("staff-1").and()
                .signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256).compact();
        assertThatThrownBy(() -> jwtService.parse(staffKeyId)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTamperedPayloadIsRejected() {
        String[] parts = staffToken().split("\\.");
        String tampered = parts[0] + "." + flipFirstChar(parts[1]) + "." + parts[2];

        assertThatThrownBy(() -> jwtService.parse(tampered)).isInstanceOf(JwtException.class);
    }

    /** Flip the first signature character: the last one carries only four bits (see legacy note). */
    @Test
    void aTamperedSignatureIsRejected() {
        String[] parts = staffToken().split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + flipFirstChar(parts[2]);

        assertThatThrownBy(() -> jwtService.parse(tampered)).isInstanceOf(JwtException.class);
    }

    private static String flipFirstChar(String segment) {
        char first = segment.charAt(0);
        return (first == 'A' ? 'B' : 'A') + segment.substring(1);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtService other = new JwtService("a-completely-different-secret-32-bytes-longX", Duration.ofHours(1));

        assertThatThrownBy(() -> jwtService.parse(other.issuePlatformAdmin(3L))).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService expiring = new JwtService(SECRET, Duration.ofSeconds(-60));

        assertThatThrownBy(() -> jwtService.parse(expiring.issuePlatformAdmin(3L))).isInstanceOf(JwtException.class);
    }

    @Test
    void weakSecretIsRejectedAtConstruction() {
        assertThatThrownBy(() -> new JwtService("too-short", Duration.ofHours(1)))
                .isInstanceOf(WeakKeyException.class);
    }

    @Test
    void everyRealmsToken_namesItsKey_issuer_andAudience() {
        assertThat(header(staffToken())).contains("\"kid\":\"staff-1\"");
        assertThat(header(jwtService.issuePlatformAdmin(3L))).contains("\"kid\":\"platform-1\"");
        assertThat(payload(jwtService.issuePlatformAdmin(3L)))
                .contains("\"iss\":\"carepath\"").contains("carepath-platform");
    }

    @Test
    void theRealmsKeys_areDerivedFromTheSecret_distinct_andNoneIsTheSecretItself() {
        byte[] staff = realmKey("STAFF");
        byte[] platform = realmKey("PLATFORM_ADMIN");

        assertThat(staff).isNotEqualTo(platform).isNotEqualTo(SECRET.getBytes(StandardCharsets.UTF_8));

        String signedHere = Jwts.builder()
                .header().keyId("platform-1").and()
                .issuer("carepath").audience().add("carepath-platform").and()
                .subject("9").claim("subject_type", "PLATFORM_ADMIN")
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(platform), Jwts.SIG.HS256)
                .compact();
        assertThat(jwtService.parse(signedHere)).isEqualTo(new ParsedToken.Platform(new PlatformAdminPrincipal(9L)));
    }

    @Test
    void aTokenSignedTheOldWay_withTheSharedSecretAndNoKeyId_isRejected() {
        String legacy = Jwts.builder()
                .subject("42").claim("subject_type", "STAFF").claim("facility_id", 7L).claim("role", "ADMIN")
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(legacy)).isInstanceOf(JwtException.class);
    }

    @Test
    void aTokenSignedWithOneRealmsKey_cannotClaimAnotherRealm() {
        String forged = staffClaims(Jwts.builder().header().keyId("platform-1").and())
                .signWith(Keys.hmacShaKeyFor(realmKey("PLATFORM_ADMIN")), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(forged)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStaffKeyIdOnATokenSignedWithThePlatformKey_failsVerification() {
        String forged = staffClaims(Jwts.builder().header().keyId("staff-1").and())
                .signWith(Keys.hmacShaKeyFor(realmKey("PLATFORM_ADMIN")), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(forged)).isInstanceOf(JwtException.class);
    }

    /** A1 R3: the legacy single-role token (no staff_types) is not a valid staff token. */
    @Test
    void aStaffTokenWithoutStaffTypes_isRejected() {
        String token = Jwts.builder().header().keyId("staff-1").and()
                .issuer("carepath").audience().add("carepath-staff").and()
                .subject("42").claim("subject_type", "STAFF").claim("facility_id", 7L).claim("person_id", 9L)
                .claim("role", "ADMIN")
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(token)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStaffTokenWithoutPerson_isRejected() {
        String token = Jwts.builder().header().keyId("staff-1").and()
                .issuer("carepath").audience().add("carepath-staff").and()
                .subject("42").claim("subject_type", "STAFF").claim("facility_id", 7L)
                .claim("staff_types", List.of("ADMIN"))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(token)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anUnknownStaffType_isRejected() {
        String token = Jwts.builder().header().keyId("staff-1").and()
                .issuer("carepath").audience().add("carepath-staff").and()
                .subject("42").claim("subject_type", "STAFF").claim("facility_id", 7L).claim("person_id", 9L)
                .claim("staff_types", List.of("LAB_TECHNICIAN"))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(Keys.hmacShaKeyFor(realmKey("STAFF")), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parse(token)).isInstanceOf(IllegalArgumentException.class);
    }

    private static io.jsonwebtoken.JwtBuilder staffClaims(io.jsonwebtoken.JwtBuilder builder) {
        return builder.issuer("carepath").audience().add("carepath-staff").and()
                .subject("42").claim("subject_type", "STAFF").claim("facility_id", 7L).claim("person_id", 9L)
                .claim("staff_types", List.of("ADMIN"))
                .expiration(Date.from(Instant.now().plusSeconds(600)));
    }

    /** HMAC-SHA256(secret, "carepath/jwt/" + realm): the derivation JwtService documents. */
    private static byte[] realmKey(String realm) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("carepath/jwt/" + realm).getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String header(String token) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);
    }

    private static String payload(String token) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
    }
}
