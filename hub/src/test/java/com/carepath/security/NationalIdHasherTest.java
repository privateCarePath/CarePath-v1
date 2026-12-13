package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link NationalIdHasher}: the keyed hash is deterministic and
 * pepper-dependent (the property that makes a stored hash useless to an attacker
 * without the server-side pepper), and a missing pepper fails fast.
 */
class NationalIdHasherTest {

    private static final String PINNED_PEPPER = "pinned-test-pepper-0123456789abcdef";

    private static NationalIdHasher hasher(String pepper) {
        CarePathSecurityProperties properties = new CarePathSecurityProperties();
        properties.setNationalIdPepper(pepper);
        return new NationalIdHasher(properties);
    }

    @Test
    void hashIsDeterministicAnd64HexChars() {
        NationalIdHasher hasher = hasher("pepper-value");

        String a = hasher.hash("29001011234567");
        String b = hasher.hash("29001011234567");

        assertThat(a).isEqualTo(b);
        assertThat(a).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void trimsSurroundingWhitespaceBeforeHashing() {
        NationalIdHasher hasher = hasher("pepper-value");
        assertThat(hasher.hash("  29001011234567 ")).isEqualTo(hasher.hash("29001011234567"));
    }

    @Test
    void differentPepperYieldsDifferentHash() {
        String withOnePepper = hasher("pepper-one").hash("29001011234567");
        String withAnother = hasher("pepper-two").hash("29001011234567");
        assertThat(withOnePepper).isNotEqualTo(withAnother);
    }

    @Test
    void differentNationalIdYieldsDifferentHash() {
        NationalIdHasher hasher = hasher("pepper-value");
        assertThat(hasher.hash("29001011234567")).isNotEqualTo(hasher.hash("29001011234568"));
    }

    @Test
    void blankPepperIsRejectedAtConstruction() {
        assertThatThrownBy(() -> hasher("   ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> hasher(null)).isInstanceOf(IllegalStateException.class);
    }

    /** R7: HMAC-SHA256 keyed with the UTF-8 bytes of the pepper, pinned to one known value. */
    @Test
    void matchesThePinnedHmacVector() {
        assertThat(hasher(PINNED_PEPPER).hash("29001011234567"))
                .isEqualTo("39c125f93e07de6af502ee09effc8f9d7a3943d2161df13d200680c9f75f9fcb");
    }

    /** D9: the legacy SHA-256(pepper || id) form must not come back by accident. */
    @Test
    void isHmacNotLegacySha256() throws Exception {
        String legacy = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((PINNED_PEPPER + "29001011234567").getBytes(StandardCharsets.UTF_8)));

        assertThat(legacy).isEqualTo("a48b1b3ed13653b2e3c46ff22d45e89b43f007ea97755822ae54f16d70eeb68c");
        assertThat(hasher(PINNED_PEPPER).hash("29001011234567")).isNotEqualTo(legacy);
    }
}
