package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.security.RateLimitKeys.Realm;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Rate-limit keys are keyed HMACs: stable, realm-separated, and never plaintext. */
class RateLimitKeysTest {

    private static final String SECRET = "unit-test-rate-limit-key-secret-0123456789";

    private final RateLimitKeys keys = new RateLimitKeys(SECRET, new ClientAddressResolver());

    @Test
    void accountKeyIsNotPlaintext() {
        String identifier = "nurse.amal@clinic.example";

        String key = keys.account(Realm.STAFF, identifier);

        assertThat(key).doesNotContain(identifier).doesNotContain("amal").doesNotContain("STAFF")
                .matches("[0-9a-f]{64}");
    }

    @Test
    void sameInputSameKey() {
        assertThat(keys.account(Realm.PATIENT, "patient@example.org"))
                .isEqualTo(keys.account(Realm.PATIENT, "patient@example.org"))
                .isEqualTo(new RateLimitKeys(SECRET, new ClientAddressResolver())
                        .account(Realm.PATIENT, "patient@example.org"));
    }

    @Test
    void realmsDoNotCollide() {
        String staff = keys.account(Realm.STAFF, "same-identifier");
        String patient = keys.account(Realm.PATIENT, "same-identifier");
        String platform = keys.account(Realm.PLATFORM, "same-identifier");

        assertThat(staff).isNotEqualTo(patient).isNotEqualTo(platform);
        assertThat(patient).isNotEqualTo(platform);
    }

    @Test
    void differentSecretDifferentKey() {
        RateLimitKeys other = new RateLimitKeys("another-rate-limit-key-secret-0123456789-xyz",
                new ClientAddressResolver());

        assertThat(other.account(Realm.STAFF, "someone")).isNotEqualTo(keys.account(Realm.STAFF, "someone"));
    }

    @Test
    void nationalIdNeverAppearsInKey() {
        // Project rule: a national ID is never a rate-limit key. Even if a caller
        // wrongly passed one as the identifier, the key must not carry it.
        String nationalId = "29801011234567";

        for (Realm realm : Realm.values()) {
            assertThat(keys.account(realm, nationalId)).doesNotContain(nationalId).matches("[0-9a-f]{64}");
        }
    }

    @Test
    void aNullOrBlankRealmOrIdentifierIsRejected() {
        assertThatThrownBy(() -> keys.account((Realm) null, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys.account(Realm.STAFF, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys.account(Realm.STAFF, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys.account(Realm.STAFF, "   ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBlankSecretIsRejected() {
        assertThatThrownBy(() -> new RateLimitKeys("", new ClientAddressResolver()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitKeys(null, new ClientAddressResolver()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ipKeyIsTheResolvedClientAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.9");
        request.addHeader("X-Forwarded-For", "1.2.3.4");

        assertThat(keys.ip(request)).isEqualTo("203.0.113.9");
    }
}
