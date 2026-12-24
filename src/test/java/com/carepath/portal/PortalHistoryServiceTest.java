package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.carepath.config.RateLimitConfig;
import com.carepath.pdf.PdfPrinter;
import com.carepath.pdf.PrintTooLongException;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** Who may print now: five files in ten minutes per account, and two at once on the server. */
class PortalHistoryServiceTest {

    private final PortalVisitService visits = mock(PortalVisitService.class);
    private final RateLimitConfig rateLimits = mock(RateLimitConfig.class);
    private final RateLimiter limiter = mock(RateLimiter.class);

    @BeforeEach
    void setUp() {
        when(rateLimits.limiter(anyString(), anyInt(), any(), any())).thenReturn(limiter);
        when(limiter.tryConsume(anyString())).thenReturn(true);
        when(visits.history(anyLong()))
                .thenReturn(new PortalHistory("Mona Ali", null, 0, List.of()));
    }

    @Test
    void aThirdDownload_waitsThenIsBusy() throws Exception {
        CountDownLatch printing = new CountDownLatch(2);
        CountDownLatch finish = new CountDownLatch(1);
        PortalHistoryService service = service(() -> {
            printing.countDown();
            await(finish);
            return new byte[] {1};
        });
        ExecutorService patients = Executors.newFixedThreadPool(2);
        try {
            List<Future<byte[]>> first = List.of(patients.submit(() -> service.pdf(1, PdfLanguage.AR)),
                    patients.submit(() -> service.pdf(2, PdfLanguage.EN)));
            assertThat(printing.await(10, TimeUnit.SECONDS)).isTrue();

            assertRefused(() -> service.pdf(3, PdfLanguage.AR), DomainError.PORTAL_PDF_BUSY);
            verify(visits, never()).history(3);
            verify(limiter, never()).tryConsume("account:3");

            finish.countDown();
            for (Future<byte[]> file : first) {
                assertThat(file.get(10, TimeUnit.SECONDS)).containsExactly(1);
            }
            assertThat(service.pdf(3, PdfLanguage.AR)).containsExactly(1);
        } finally {
            finish.countDown();
            patients.shutdownNow();
        }
    }

    /** After a slow download a patient taps again, or has the portal open twice. */
    @Test
    void onePatient_takesOnePlace() throws Exception {
        CountDownLatch printing = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        PortalHistoryService service = service(() -> {
            printing.countDown();
            await(finish);
            return new byte[] {1};
        });
        ExecutorService patients = Executors.newFixedThreadPool(2);
        try {
            Future<byte[]> first = patients.submit(() -> service.pdf(1, PdfLanguage.AR));
            assertThat(printing.await(10, TimeUnit.SECONDS)).isTrue();

            assertRefused(() -> service.pdf(1, PdfLanguage.EN), DomainError.PORTAL_PDF_IN_PROGRESS);
            verify(limiter, times(1)).tryConsume("account:1");
            verify(visits, times(1)).history(1);
            Future<byte[]> another = patients.submit(() -> service.pdf(2, PdfLanguage.AR));
            verify(visits, timeout(10_000)).history(2);

            finish.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).containsExactly(1);
            assertThat(another.get(10, TimeUnit.SECONDS)).containsExactly(1);
            assertThat(service.pdf(1, PdfLanguage.EN)).containsExactly(1);
        } finally {
            finish.countDown();
            patients.shutdownNow();
        }
    }

    /** The patient would wait for nothing: their browser has given up by then. */
    @Test
    void aPrintThatTakesTooLong_isRefused_andGivesThePlaceBack() {
        int[] calls = {0};
        PortalHistoryService service = service(() -> {
            if (++calls[0] <= 2) {
                throw new PrintTooLongException();
            }
            return new byte[] {1};
        });

        for (int i = 0; i < 2; i++) {
            assertRefused(() -> service.pdf(1, PdfLanguage.AR), DomainError.PORTAL_HISTORY_TOO_LONG);
        }
        assertThat(service.pdf(1, PdfLanguage.AR)).containsExactly(1);
    }

    @Test
    void aFailedPrint_givesThePlaceBack() {
        int[] calls = {0};
        PortalHistoryService service = service(() -> {
            if (++calls[0] <= 2) {
                throw new IllegalStateException("broken");
            }
            return new byte[] {1};
        });

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.pdf(1, PdfLanguage.AR)).isInstanceOf(IllegalStateException.class);
        }
        assertThat(service.pdf(1, PdfLanguage.AR)).containsExactly(1);
    }

    @Test
    void aRefusedDownload_readsNothing_andRedisDownLetsPatientsDownload() {
        PortalHistoryService service = service(() -> new byte[] {1});
        verify(rateLimits).limiter("portal-pdf-account", 5, Duration.ofMinutes(10), FailMode.OPEN);
        when(limiter.tryConsume("account:9")).thenReturn(false);

        for (int i = 0; i < 3; i++) {
            assertRefused(() -> service.pdf(9, PdfLanguage.AR), DomainError.PORTAL_PDF_RATE_LIMITED);
        }
        verifyNoInteractions(visits);
    }

    private PortalHistoryService service(Supplier<byte[]> print) {
        PdfPrinter printer = new PdfPrinter() {
            @Override
            public byte[] print(Document page, boolean rightToLeft) {
                return print.get();
            }

            @Override
            public boolean hasGlyph(int codePoint) {
                return true;
            }
        };
        return new PortalHistoryService(visits, printer, rateLimits, new CarePathSecurityProperties(),
                Duration.ofMillis(100));
    }

    private static void assertRefused(ThrowingCallable call, DomainError error) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DomainException.class,
                refused -> assertThat(refused.error()).isEqualTo(error));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
