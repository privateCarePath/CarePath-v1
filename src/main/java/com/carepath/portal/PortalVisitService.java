package com.carepath.portal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.audit.ClinicFile;
import com.carepath.config.RateLimitConfig;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PortalVisitRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.VisitNesting;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalVisitResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The patient's own visits, from every clinic linked to their account (POR-9 to POR-12). No tenant
 * is bound: the account's active links are the scope, read again on every request, so a clinic that
 * removed access is gone from the next one. A suspended clinic's visits stay, because the history is
 * the patient's. Each read is logged at the clinics it touched, in the same transaction. Those rows
 * can't be deleted, so one account's reads are limited, which slows down a script that would fill the
 * clinic's log. The allowance is spent before the transaction starts: a transaction holds a database
 * connection, and a hung Redis would keep it from the staff's requests.
 */
@Service
public class PortalVisitService {

    static final VisitNesting.Shape<PortalVisitRow> SHAPE = new VisitNesting.Shape<>(
            PortalVisitRow::getId, PortalVisitRow::getAmendsVisitId, row -> utc(row.getCreatedAt()));

    private final PortalVisitRepository visits;
    private final PatientAccountLinkRepository links;
    private final AccessLogWriter accessLog;
    private final RateLimiter readLimiter;
    private final TransactionTemplate transaction;
    private final TransactionTemplate snapshot;

    public PortalVisitService(PortalVisitRepository visits, PatientAccountLinkRepository links,
                              AccessLogWriter accessLog, RateLimitConfig rateLimits,
                              CarePathSecurityProperties properties, PlatformTransactionManager transactionManager) {
        this.visits = visits;
        this.links = links;
        this.accessLog = accessLog;
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getPortalVisitsAccount();
        // Open: with Redis down, patients still read their own history.
        this.readLimiter = rateLimits.limiter("portal-visits-account", bucket.getCapacity(), bucket.getWindow(),
                FailMode.OPEN);
        this.transaction = new TransactionTemplate(transactionManager);
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * Every visit, newest first, without notes. One log row per linked file, one with no visits included.
     * Both reads see one snapshot, so a clinic linked in between can't show visits without a row.
     */
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalVisitResponse> list(long accountId) {
        spendOneRead(accountId);
        return snapshot.execute(tx -> {
            accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_HISTORY, accountId, links.findActiveFiles(accountId));
            return VisitNesting.nest(visits.findVisible(accountId), SHAPE,
                    (row, corrections) -> view(row, corrections, false));
        });
    }

    /**
     * One visit with its notes. It is picked from the same nested list, so whatever the list leaves
     * out is a 404 here too; a nested correction is read under its visit, not on its own.
     */
    @PreAuthorize("hasRole('PATIENT')")
    public PortalVisitResponse visit(long accountId, long visitId) {
        spendOneRead(accountId);
        return transaction.execute(tx -> read(accountId, visitId));
    }

    private PortalVisitResponse read(long accountId, long visitId) {
        return VisitNesting.nest(visits.findVisible(accountId), SHAPE, Opened::new).stream()
                .filter(opened -> opened.row().getId() == visitId)
                .findFirst()
                .map(opened -> {
                    PortalVisitRow row = opened.row();
                    accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_VISIT, accountId,
                            List.of(new ClinicFile(row.getFacilityId(), row.getPatientId(), row.getPersonId())));
                    return view(row, opened.corrections(), true);
                })
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
    }

    /** Reviewing spends from the same allowance as reading. */
    void spendOneRead(long accountId) {
        if (!readLimiter.tryConsume("account:" + accountId)) {
            throw new DomainException(DomainError.PORTAL_VISITS_RATE_LIMITED);
        }
    }

    private record Opened(PortalVisitRow row, List<PortalVisitRow> corrections) {
    }

    private static PortalVisitResponse view(PortalVisitRow v, List<PortalVisitRow> corrections, boolean withNotes) {
        return new PortalVisitResponse(v.getId(), v.getClinic(), v.getDoctorName(), v.getDoctorSpecialty(),
                v.getDepartmentName(), utc(v.getVisitDatetime()), v.getDiagnosis(), v.getNotes() != null,
                withNotes ? v.getNotes() : null, v.getAmendmentReason(), utc(v.getCreatedAt()),
                corrections.stream().map(c -> correction(c, withNotes)).toList());
    }

    private static PortalCorrection correction(PortalVisitRow c, boolean withNotes) {
        return new PortalCorrection(c.getId(), c.getDoctorName(), c.getDoctorSpecialty(), c.getDiagnosis(),
                c.getNotes() != null, withNotes ? c.getNotes() : null, c.getAmendmentReason(), utc(c.getCreatedAt()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
