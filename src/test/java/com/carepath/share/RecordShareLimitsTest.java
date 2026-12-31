package com.carepath.share;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.carepath.audit.AccessLogWriter;
import com.carepath.config.AppProperties;
import com.carepath.config.RateLimitConfig;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.portal.PortalVisitService;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.RecordShareRepository;
import com.carepath.repository.RecordShareRequestRepository;
import com.carepath.repository.SharedRecordRepository;
import com.carepath.security.AuthenticatedUser;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.PatientPrincipal;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.AgreeRecordShareRequest;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

/** The three allowances (SHR-13), each spent before a transaction starts and before anything is read or written. */
class RecordShareLimitsTest {

    private final RecordShareRequestRepository requests = mock(RecordShareRequestRepository.class);
    private final RecordShareRepository shares = mock(RecordShareRepository.class);
    private final SharedRecordRepository shared = mock(SharedRecordRepository.class);
    private final PatientRepository patients = mock(PatientRepository.class);
    private final PatientAccountRepository accounts = mock(PatientAccountRepository.class);
    private final AccessLogWriter accessLog = mock(AccessLogWriter.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final RateLimitConfig rateLimits = mock(RateLimitConfig.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final CarePathSecurityProperties properties = new CarePathSecurityProperties();

    @BeforeEach
    void aDoctorIsSignedIn_andTheAllowanceIsSpent() {
        when(rateLimits.limiter(anyString(), anyInt(), any(), any())).thenReturn(limiter);
        when(limiter.tryConsume(anyString())).thenReturn(false);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(7L, 3L, 5L, Set.of(StaffType.DOCTOR), 0), null, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void asking() {
        var service = new RecordShareRequestService(patients, requests, shared, mock(StaffGrants.class),
                mock(DoctorGate.class), mock(AppProperties.class), RecordSharing.TRIAL, rateLimits, properties, transactions);
        verify(rateLimits).limiter("record-share-request-user", 20, Duration.ofHours(1), FailMode.CLOSED);
        refused(() -> service.ask(4), "user:7");
    }

    @Test
    void reading() {
        var service = new SharedRecordService(shared, accessLog, rateLimits, properties, transactions);
        verify(rateLimits).limiter("record-share-read-user", 30, Duration.ofMinutes(10), FailMode.OPEN);
        refused(() -> service.read(4), "user:7");
    }

    @Test
    void openingAgreeingAndRefusing_shareOne() {
        var service = new RecordShareConsentService(requests, shares, accounts,
                new PatientShareService(shares, mock(PortalVisitService.class), transactions), RecordSharing.TRIAL,
                rateLimits, properties, transactions);
        verify(rateLimits).limiter("record-share-answer-account", 20, Duration.ofMinutes(10), FailMode.CLOSED);
        PatientPrincipal patient = new PatientPrincipal(9L, 0);
        refused(() -> service.open(patient, "t", ShareLanguage.AR), "account:9");
        refused(() -> service.agree(patient, new AgreeRecordShareRequest("t", List.of(1L), "draft-1", ShareLanguage.AR)),
                "account:9");
        refused(() -> service.refuse(patient, "t"), "account:9");
    }

    private void refused(ThrowingCallable call, String key) {
        org.mockito.Mockito.clearInvocations(limiter);
        assertThatThrownBy(call).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.error()).isEqualTo(DomainError.RATE_LIMITED));
        verify(limiter).tryConsume(key);
        verifyNoInteractions(requests, shares, shared, patients, accounts, accessLog, transactions);
    }
}
