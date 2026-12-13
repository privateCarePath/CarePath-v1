package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.carepath.repository.IdentityVerificationRepository;
import com.carepath.repository.PersonRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.security.NationalIdHasher;
import com.carepath.security.RateLimitUnavailableException;
import com.carepath.security.RateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The identity check spends one token per attempt, per staff member, before
 * anything else, and refuses when the limiter's store is down (D17).
 */
class IdentityVerificationRateLimitTest {

    private static final String CARD = "29001011234567";

    private final PersonRepository persons = mock(PersonRepository.class);
    private final StaffRoleRepository staffRoles = mock(StaffRoleRepository.class);
    private final IdentityVerificationRepository verifications = mock(IdentityVerificationRepository.class);
    private final IdentityVerificationRecorder recorder = mock(IdentityVerificationRecorder.class);
    private final NationalIdHasher hasher = mock(NationalIdHasher.class);
    private final RateLimiter limiter = mock(RateLimiter.class);

    private final IdentityVerificationService service =
            new IdentityVerificationService(persons, staffRoles, verifications, recorder, hasher, limiter);

    @Test
    void refusedTokenStopsBeforeAnyLookup() {
        when(limiter.tryConsume(anyString())).thenReturn(false);

        assertThatThrownBy(() -> service.verifyAtClinic(7L, CARD, 3L, 42L))
                .isInstanceOfSatisfying(DomainException.class,
                        ex -> assertThat(ex.error()).isEqualTo(DomainError.IDENTITY_CHECK_RATE_LIMITED));

        verifyNoInteractions(staffRoles, persons, verifications, recorder, hasher);
    }

    @Test
    void unavailableStoreFailsClosed() {
        RateLimitUnavailableException down = new RateLimitUnavailableException();
        when(limiter.tryConsume(anyString())).thenThrow(down);

        assertThatThrownBy(() -> service.verifyAtClinic(7L, CARD, 3L, 42L)).isSameAs(down);

        verifyNoInteractions(staffRoles, persons, verifications, recorder, hasher);
    }

    @Test
    void keyIsTheStaffRoleNeverTheNumber() {
        when(limiter.tryConsume(anyString())).thenReturn(false);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);

        assertThatThrownBy(() -> service.verifyAtClinic(7L, CARD, 3L, 42L)).isInstanceOf(DomainException.class);

        verify(limiter).tryConsume(key.capture());
        assertThat(key.getValue()).isEqualTo("staff-role:42");
    }
}
