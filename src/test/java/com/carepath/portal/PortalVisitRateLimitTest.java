package com.carepath.portal;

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

import com.carepath.audit.AccessLogWriter;
import com.carepath.config.RateLimitConfig;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PortalAccessLogRepository;
import com.carepath.repository.PortalReviewRepository;
import com.carepath.repository.PortalVisitRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** One allowance for the list, a single visit and the access log, spent before anything is read or logged. */
class PortalVisitRateLimitTest {

    private final PortalVisitRepository visits = mock(PortalVisitRepository.class);
    private final PortalReviewRepository reviews = mock(PortalReviewRepository.class);
    private final PatientAccountLinkRepository links = mock(PatientAccountLinkRepository.class);
    private final PortalAccessLogRepository opened = mock(PortalAccessLogRepository.class);
    private final AccessLogWriter accessLog = mock(AccessLogWriter.class);
    private final RateLimitConfig rateLimits = mock(RateLimitConfig.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

    @Test
    void aRefusedRead_readsNothingAndLogsNothing_andRedisDownLetsPatientsRead() {
        when(rateLimits.limiter(anyString(), anyInt(), any(), any())).thenReturn(limiter);
        PortalVisitService service = new PortalVisitService(visits, reviews, links, accessLog, rateLimits,
                new CarePathSecurityProperties(), transactions);
        verify(rateLimits).limiter("portal-visits-account", 30, Duration.ofMinutes(1), FailMode.OPEN);

        when(limiter.tryConsume("account:9")).thenReturn(false);
        assertThatThrownBy(() -> service.list(9)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.visit(9, 4)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> new PortalAccessLogService(opened, service, mock(PortalCursorCipher.class)).page(9, null, null))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.error()).isEqualTo(DomainError.PORTAL_VISITS_RATE_LIMITED));

        verifyNoInteractions(visits, reviews, links, accessLog, transactions, opened);
    }
}
