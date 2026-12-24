package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Set;

import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.RateLimitUnavailableException;
import com.carepath.security.RateLimiter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Guessing the current password is limited, and when the limiter is down nobody may guess (STP-8). */
class MyAccountPasswordLimitTest {

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final MyAccountService service =
            new MyAccountService(users, null, null, encoder, null, null, null, null, null, limiter);

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                new AuthenticatedUser(42L, 3L, 7L, Set.of(StaffType.NURSE), 0), null));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aRefusedTry_stopsBeforeThePasswordIsRead() {
        when(limiter.tryConsume(anyString())).thenReturn(false);

        assertThatThrownBy(() -> service.changePassword("current", "New-Password-2"))
                .isInstanceOfSatisfying(DomainException.class,
                        ex -> assertThat(ex.error()).isEqualTo(DomainError.RATE_LIMITED));

        verify(limiter).tryConsume("user:42");
        verifyNoInteractions(users, encoder);
    }

    @Test
    void theLimiterDown_refuses() {
        RateLimitUnavailableException down = new RateLimitUnavailableException();
        when(limiter.tryConsume(anyString())).thenThrow(down);

        assertThatThrownBy(() -> service.changePassword("current", "New-Password-2")).isSameAs(down);

        verifyNoInteractions(users, encoder);
    }
}
