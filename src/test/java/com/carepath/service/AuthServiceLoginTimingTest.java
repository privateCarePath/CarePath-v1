package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.carepath.domain.AppUser;
import com.carepath.repository.AppUserRepository;
import com.carepath.web.dto.LoginRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/** AUTH-R9: every failing branch costs one BCrypt check, so timing says nothing about which one it was. */
class AuthServiceLoginTimingTest {

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private AuthService auth;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("$2a$10$dummy");
        when(attempts.staffKey(any(Long.class), anyString())).thenReturn("k");
        auth = new AuthService(users, null, encoder, attempts, null, null, null, null, null, null);
    }

    @Test
    void anInactiveAccount_isCheckedAgainstItsPasswordFirst_andIsBadCredentials() {
        AppUser inactive = user(false, "$2a$10$real");
        when(users.findByEmail("a@b.test")).thenReturn(Optional.of(inactive));
        when(encoder.matches("pw", "$2a$10$real")).thenReturn(true);

        assertThatThrownBy(() -> auth.login(new LoginRequest("a@b.test", "pw", 1L)))
                .isInstanceOf(DomainException.class);
        verify(encoder).matches("pw", "$2a$10$real");
    }

    @Test
    void aWrongPassword_anUnknownEmail_anInvitedAccount_allRunBcrypt() {
        when(users.findByEmail("unknown@b.test")).thenReturn(Optional.empty());
        when(users.findByEmail("wrong@b.test")).thenReturn(Optional.of(user(true, "$2a$10$real")));
        when(users.findByEmail("invited@b.test")).thenReturn(Optional.of(user(false, null)));

        for (String email : new String[] {"unknown@b.test", "wrong@b.test", "invited@b.test"}) {
            assertThatThrownBy(() -> auth.login(new LoginRequest(email, "pw", 1L))).isInstanceOf(DomainException.class);
        }
        verify(encoder, times(3)).matches(eq("pw"), anyString());
        verify(attempts, times(3)).recordFailure("k");
    }

    private static AppUser user(boolean active, String hash) {
        AppUser user = new AppUser();
        user.setActive(active);
        user.setPassword(hash, java.time.OffsetDateTime.now(), null);
        user.setFacilityId(1L);
        return user;
    }
}
