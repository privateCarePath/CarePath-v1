package com.carepath.portal;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import com.carepath.config.RateLimitConfig;
import com.carepath.pdf.PdfPrinter;
import com.carepath.pdf.PrintTooLongException;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * The patient's visits as a PDF. A long history takes seconds and a few hundred megabytes to print, so the
 * server prints two at a time and a third patient waits a moment for a place. The place is taken before the
 * history is read, and the file is printed after the reading transaction has ended, so that no database
 * connection waits for a printer. One patient takes one place at most, and a download counts towards their
 * allowance only once they have it.
 */
@Service
public class PortalHistoryService {

    private static final Logger log = LoggerFactory.getLogger(PortalHistoryService.class);

    public static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    private static final int PLACES = 2;

    private final PortalVisitService visits;
    private final PdfPrinter printer;
    private final RateLimiter limiter;
    private final Duration wait;
    private final Semaphore places = new Semaphore(PLACES, true);
    /** The accounts that wait for a place or have one. A print goes on after the browser has given up. */
    private final Set<Long> underway = ConcurrentHashMap.newKeySet();

    @Autowired
    public PortalHistoryService(PortalVisitService visits, PdfPrinter printer, RateLimitConfig rateLimits,
                                CarePathSecurityProperties properties) {
        this(visits, printer, rateLimits, properties, Duration.ofSeconds(10));
    }

    PortalHistoryService(PortalVisitService visits, PdfPrinter printer, RateLimitConfig rateLimits,
                         CarePathSecurityProperties properties, Duration wait) {
        this.visits = visits;
        this.printer = printer;
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getPortalPdfAccount();
        this.limiter = rateLimits.limiter("portal-pdf-account", bucket.getCapacity(), bucket.getWindow(),
                FailMode.OPEN);
        this.wait = wait;
    }

    @PreAuthorize("hasRole('PATIENT')")
    public byte[] pdf(long accountId, PdfLanguage language) {
        if (!underway.add(accountId)) {
            throw new DomainException(DomainError.PORTAL_PDF_IN_PROGRESS);
        }
        try {
            takeAPlace();
            try {
                return print(accountId, language);
            } finally {
                places.release();
            }
        } finally {
            underway.remove(accountId);
        }
    }

    private byte[] print(long accountId, PdfLanguage language) {
        if (!limiter.tryConsume("account:" + accountId)) {
            throw new DomainException(DomainError.PORTAL_PDF_RATE_LIMITED);
        }
        PortalHistory history = visits.history(accountId);
        try {
            return printer.print(HistoryDocument.of(history, language, LocalDate.now(CAIRO), printer::hasGlyph),
                    language.rightToLeft());
        } catch (PrintTooLongException e) {
            log.warn("A patient's PDF was stopped at the time limit; the history has {} visits",
                    history.visits().size());
            throw new DomainException(DomainError.PORTAL_HISTORY_TOO_LONG);
        }
    }

    private void takeAPlace() {
        boolean taken = false;
        try {
            taken = places.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!taken) {
            throw new DomainException(DomainError.PORTAL_PDF_BUSY);
        }
    }
}
