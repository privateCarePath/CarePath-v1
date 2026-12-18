package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;

import com.carepath.domain.PlatformAdmin;
import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.repository.PlatformAdminRepository;
import com.carepath.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Ported from legacy: the platform login's order of checks, lockout and audit (STF-R12, AUTH-R9). */
class PlatformAdminLoginDefencesTest {

    private final PlatformAdminRepository admins = mock(PlatformAdminRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final PlatformAdminAuditWriter audit = mock(PlatformAdminAuditWriter.class);
    private final PlatformSessionService sessions = mock(PlatformSessionService.class);
    private final JwtService jwt = new JwtService("unit-test-secret-that-is-at-least-32-bytes-long!!", Duration.ofMinutes(15));
    private PlatformAuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("$2a$10$dummy");
        when(attempts.platformKey("ops@p.test")).thenReturn("k");
        service = new PlatformAuthService(admins, encoder, attempts, audit, jwt, sessions);
    }

    @Test
    void aLockedAccount_isRefusedBeforeThePasswordIsEvenChecked_andTheAttemptIsAudited() {
        doThrow(new AccountLockedException(Duration.ofMinutes(1))).when(attempts).assertNotLocked("k");

        assertThatThrownBy(() -> service.login("ops@p.test", "pw")).isInstanceOf(AccountLockedException.class);
        verify(encoder, never()).matches(anyString(), anyString());
        verify(audit).recordSession(PlatformAdminAuditAction.LOGIN_FAILED, null, "locked out");
    }

    @Test
    void aWrongPassword_countsTowardLockout_andIsAuditedAgainstTheAdmin() {
        PlatformAdmin found = admin(7L, true);
        when(admins.findByEmail("ops@p.test")).thenReturn(Optional.of(found));
        when(encoder.matches("pw", "$2a$10$real")).thenReturn(false);

        assertThatThrownBy(() -> service.login("ops@p.test", "pw")).isInstanceOf(DomainException.class);
        verify(attempts).recordFailure("k");
        verify(audit).recordSession(PlatformAdminAuditAction.LOGIN_FAILED, 7L, "wrong password");
    }

    @Test
    void anUnknownEmail_countsTowardLockoutExactlyLikeARealOne_andIsAuditedWithNoAdmin() {
        when(admins.findByEmail("ops@p.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(" OPS@p.test ", "pw")).isInstanceOf(DomainException.class);
        verify(attempts).recordFailure("k");
        verify(encoder).matches("pw", "$2a$10$dummy");
        verify(audit).recordSession(PlatformAdminAuditAction.LOGIN_FAILED, null, "unknown account");
    }

    @Test
    void anInactiveAccount_withTheRightPassword_isStillAFailure() {
        PlatformAdmin found = admin(7L, false);
        when(admins.findByEmail("ops@p.test")).thenReturn(Optional.of(found));
        when(encoder.matches("pw", "$2a$10$real")).thenReturn(true);

        assertThatThrownBy(() -> service.login("ops@p.test", "pw")).isInstanceOf(DomainException.class);
        verify(audit).recordSession(PlatformAdminAuditAction.LOGIN_FAILED, 7L, "inactive account");
    }

    @Test
    void aSuccess_clearsTheFailureCount_isAudited_andIssuesAToken() {
        PlatformAdmin found = admin(7L, true);
        when(admins.findByEmail("ops@p.test")).thenReturn(Optional.of(found));
        when(encoder.matches("pw", "$2a$10$real")).thenReturn(true);

        when(sessions.issue(org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PlatformSessionService.IssuedToken("raw", java.time.OffsetDateTime.now().plusMinutes(30)));

        String token = service.login("ops@p.test", "pw").body().token();

        verify(attempts).recordSuccess("k");
        verify(audit).recordSession(PlatformAdminAuditAction.LOGIN_SUCCEEDED, 7L, null);
        assertThat(jwt.parse(token)).isEqualTo(new com.carepath.security.ParsedToken.Platform(
                new com.carepath.security.PlatformAdminPrincipal(7L)));
    }

    static PlatformAdmin admin(long id, boolean active) {
        PlatformAdmin admin = mock(PlatformAdmin.class);
        when(admin.getId()).thenReturn(id);
        when(admin.isActive()).thenReturn(active);
        when(admin.getPasswordHash()).thenReturn("$2a$10$real");
        return admin;
    }
}
