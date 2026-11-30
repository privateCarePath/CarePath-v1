package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import com.carepath.security.CarePathSecurityProperties;
import org.junit.jupiter.api.Test;

/** The backoff curve and the key scheme (AUTH-R6, AUTH-R1/R4). Lifecycle cases: LoginAttemptServiceIT. */
class LoginAttemptServiceTest {

    private final LoginAttemptService service = new LoginAttemptService(null, properties());

    private static CarePathSecurityProperties properties() {
        CarePathSecurityProperties properties = new CarePathSecurityProperties();
        properties.getLockout().setMaxFailures(5);
        properties.getLockout().setBaseLockout(Duration.ofMinutes(1));
        properties.getLockout().setMaxLockout(Duration.ofMinutes(30));
        properties.getRateLimit().setKeySecret("unit-test-rate-limit-key-secret-0123456789");
        return properties;
    }

    @Test
    void backoffDoublesWithEachFailurePastTheThreshold() {
        assertThat(service.lockoutFor(5)).isEqualTo(Duration.ofMinutes(1));
        assertThat(service.lockoutFor(6)).isEqualTo(Duration.ofMinutes(2));
        assertThat(service.lockoutFor(7)).isEqualTo(Duration.ofMinutes(4));
        assertThat(service.lockoutFor(8)).isEqualTo(Duration.ofMinutes(8));
        assertThat(service.lockoutFor(9)).isEqualTo(Duration.ofMinutes(16));
    }

    @Test
    void backoffIsCappedAtTheConfiguredMaximum() {
        assertThat(service.lockoutFor(10)).isEqualTo(Duration.ofMinutes(30));
        assertThat(service.lockoutFor(50)).isEqualTo(Duration.ofMinutes(30));
        assertThat(service.lockoutFor(1_000)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void keysSeparateTheRealms_scopeStaffByFacility_andIgnoreCase() {
        assertThat(service.staffKey(1L, "a@b.example")).isNotEqualTo(service.staffKey(2L, "a@b.example"));
        assertThat(service.staffKey(1L, "a@b.example")).isNotEqualTo(service.platformKey("a@b.example"));
        assertThat(service.platformKey("  A@B.example ")).isEqualTo(service.platformKey("a@b.example"));
    }

    @Test
    void keysAreHex64Hmacs_carryingNoEmail() {
        String key = service.staffKey(1L, "mona@example.test");

        assertThat(key).matches("[0-9a-f]{64}").doesNotContain("mona");
    }

    /** A0 carry (${X:} is "", not null): a blank key secret is refused by name, not with an opaque JCE error. */
    @Test
    void aBlankKeySecret_isRefusedAtConstruction() {
        CarePathSecurityProperties blank = properties();
        blank.getRateLimit().setKeySecret("");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new LoginAttemptService(null, blank))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("carepath.security.rate-limit.key-secret");
    }
}
