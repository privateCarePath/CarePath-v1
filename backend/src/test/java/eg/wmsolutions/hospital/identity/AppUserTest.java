package eg.wmsolutions.hospital.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AppUserTest {
    @Test
    void locksAfterTooManyFailuresAndUnlocksOnSuccess() {
        AppUser u = new AppUser(UUID.randomUUID(), "nurse.a", "Nurse A", EnumSet.of(Department.NURSE));
        Instant now = Instant.parse("2026-12-10T08:00:00Z");
        for (int i = 0; i < 4; i++) {
            u.recordFailedLogin(now, 5, Duration.ofMinutes(15));
        }
        assertThat(u.isLocked(now)).isFalse();
        u.recordFailedLogin(now, 5, Duration.ofMinutes(15));
        assertThat(u.isLocked(now)).isTrue();
        assertThat(u.isLocked(now.plus(Duration.ofMinutes(16)))).isFalse();
        u.recordLogin(now.plus(Duration.ofMinutes(16)));
        assertThat(u.getLockedUntil()).isNull();
    }
}
