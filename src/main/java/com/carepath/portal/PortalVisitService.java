package com.carepath.portal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.audit.ClinicFile;
import com.carepath.config.RateLimitConfig;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PortalReviewRepository;
import com.carepath.repository.PortalVisitRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.VisitNesting;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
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

    /** About 1,400 printed pages, which take the server half a minute. */
    private static final long MAX_CHARACTERS = 1_000_000;

    /** The order the query gives the rows in. */
    private static final Comparator<Entry> NEWEST_FIRST = Comparator
            .comparing((Entry entry) -> entry.row().getVisitDatetime())
            .thenComparing(entry -> entry.row().getId())
            .reversed();

    private final PortalVisitRepository visits;
    private final PortalReviewRepository reviews;
    private final PatientAccountLinkRepository links;
    private final AccessLogWriter accessLog;
    private final RateLimiter readLimiter;
    private final TransactionTemplate snapshot;

    public PortalVisitService(PortalVisitRepository visits, PortalReviewRepository reviews,
                              PatientAccountLinkRepository links,
                              AccessLogWriter accessLog, RateLimitConfig rateLimits,
                              CarePathSecurityProperties properties, PlatformTransactionManager transactionManager) {
        this.visits = visits;
        this.reviews = reviews;
        this.links = links;
        this.accessLog = accessLog;
        CarePathSecurityProperties.RateLimit.Bucket bucket = properties.getRateLimit().getPortalVisitsAccount();
        // Open: with Redis down, patients still read their own history.
        this.readLimiter = rateLimits.limiter("portal-visits-account", bucket.getCapacity(), bucket.getWindow(),
                FailMode.OPEN);
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * Every visit, newest first, without notes. One log row per linked file, one with no visits included.
     * All reads see one snapshot, so a clinic linked in between can't show visits without a row.
     */
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalVisitResponse> list(long accountId) {
        spendOneRead(accountId);
        return snapshot.execute(tx -> {
            accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_HISTORY, accountId, links.findActiveFiles(accountId));
            Map<Long, PortalReview> reviewed = reviews(accountId);
            return nested(accountId).stream().map(entry -> view(entry, reviewed, false)).toList();
        });
    }

    /**
     * One visit with its notes. It is picked from the same nested list, so whatever the list leaves
     * out is a 404 here too; a nested correction is read under its visit, not on its own.
     */
    @PreAuthorize("hasRole('PATIENT')")
    public PortalVisitResponse visit(long accountId, long visitId) {
        spendOneRead(accountId);
        return snapshot.execute(tx -> read(accountId, visitId));
    }

    /**
     * Everything the patient's PDF shows, with notes and without what was withdrawn. The caller limits it.
     * Too long a history is refused in here, so that it leaves no log row.
     */
    PortalHistory history(long accountId) {
        return snapshot.execute(tx -> {
            accessLog.recordPatientAccess(AuditAction.PORTAL_EXPORT_HISTORY, accountId,
                    links.findActiveFiles(accountId));
            Map<Long, PortalReview> reviewed = reviews(accountId);
            List<Entry> standing = nested(accountId).stream().filter(entry -> !entry.row().isWithdrawn()).toList();
            int clinics = (int) standing.stream().map(entry -> entry.row().getFacilityId()).distinct().count();
            Optional<PatientOnFile> patient = links.findPatientOnFile(accountId);
            PortalHistory history = new PortalHistory(patient.map(PatientOnFile::getFullName).orElse(null),
                    patient.map(PatientOnFile::getBirthDate).orElse(null), clinics,
                    standing.stream().map(entry -> view(entry, reviewed, true)).toList());
            if (history.characters() > MAX_CHARACTERS) {
                throw new DomainException(DomainError.PORTAL_HISTORY_TOO_LONG);
            }
            return history;
        });
    }

    private PortalVisitResponse read(long accountId, long visitId) {
        return nested(accountId).stream()
                .filter(entry -> entry.row().getId() == visitId)
                .findFirst()
                .map(entry -> {
                    PortalVisitRow row = entry.row();
                    accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_VISIT, accountId,
                            List.of(new ClinicFile(row.getFacilityId(), row.getPatientId(), row.getPersonId())));
                    return view(entry, reviews(accountId), true);
                })
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
    }

    /**
     * The visits with their corrections, newest first. Withdrawn versions nest only among themselves, so
     * none hides under a visit that stands, or holds one.
     */
    private List<Entry> nested(long accountId) {
        List<PortalVisitRow> visible = visits.findVisible(accountId);
        Map<Long, PortalVisitRow> byId = visible.stream()
                .collect(Collectors.toMap(PortalVisitRow::getId, Function.identity()));
        Map<Boolean, List<PortalVisitRow>> rows = visible.stream()
                .collect(Collectors.partitioningBy(PortalVisitRow::isWithdrawn));
        Set<Long> standing = rows.get(false).stream().map(row -> original(row, byId)).collect(Collectors.toSet());
        return Stream.of(rows.get(false), rows.get(true))
                .flatMap(set -> VisitNesting.nest(set, SHAPE, (row, corrections) -> new Entry(row, corrections,
                        row.isWithdrawn() && standing.contains(original(row, byId)))).stream())
                .sorted(NEWEST_FIRST)
                .toList();
    }

    /**
     * The id of the visit this version goes back to. A version voided unreported isn't among the rows, so the
     * way back ends at its id.
     */
    private static long original(PortalVisitRow version, Map<Long, PortalVisitRow> byId) {
        PortalVisitRow row = version;
        while (row.getAmendsVisitId() != null) {
            PortalVisitRow amended = byId.get(row.getAmendsVisitId());
            if (amended == null) {
                return row.getAmendsVisitId();
            }
            row = amended;
        }
        return row.getId();
    }

    /** Each reviewed version's review with its answers, by the version's id. */
    private Map<Long, PortalReview> reviews(long accountId) {
        Map<Long, List<PortalAnswer>> answers = reviews.findAnswers(accountId).stream()
                .collect(Collectors.groupingBy(PortalAnswerRow::getVisitId, Collectors.mapping(
                        a -> new PortalAnswer(a.getKind(), a.getBody(), utc(a.getCreatedAt())), Collectors.toList())));
        return reviews.findReviews(accountId).stream()
                .collect(Collectors.toMap(PortalReviewRow::getVisitId, r -> new PortalReview(r.getState(),
                        r.getReason(), r.getDetail(), utc(r.getReviewedAt()),
                        answers.getOrDefault(r.getVisitId(), List.of()))));
    }

    /** Reviewing spends from the same allowance as reading. */
    void spendOneRead(long accountId) {
        if (!readLimiter.tryConsume("account:" + accountId)) {
            throw new DomainException(DomainError.PORTAL_VISITS_RATE_LIMITED);
        }
    }

    /** {@code versionOnly}: the row was withdrawn, and another version of the same visit still stands. */
    private record Entry(PortalVisitRow row, List<PortalVisitRow> corrections, boolean versionOnly) {
    }

    private static PortalVisitResponse view(Entry entry, Map<Long, PortalReview> reviewed, boolean withNotes) {
        PortalVisitRow v = entry.row();
        return new PortalVisitResponse(v.getId(), v.getClinic(), v.getDoctorName(), v.getDoctorSpecialty(),
                v.getDepartmentName(), utc(v.getVisitDatetime()), v.getDiagnosis(), v.getNotes() != null,
                withNotes ? v.getNotes() : null, v.getAmendmentReason(), utc(v.getCreatedAt()),
                entry.corrections().stream().map(c -> correction(c, reviewed.get(c.getId()), withNotes)).toList(),
                reviewed.get(v.getId()), v.isWithdrawn(), entry.versionOnly());
    }

    private static PortalCorrection correction(PortalVisitRow c, PortalReview review, boolean withNotes) {
        return new PortalCorrection(c.getId(), c.getDoctorName(), c.getDoctorSpecialty(), c.getDiagnosis(),
                c.getNotes() != null, withNotes ? c.getNotes() : null, c.getAmendmentReason(), utc(c.getCreatedAt()),
                review);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
