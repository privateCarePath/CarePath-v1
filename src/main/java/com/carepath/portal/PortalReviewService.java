package com.carepath.portal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.audit.ClinicFile;
import com.carepath.repository.PortalReviewRepository;
import com.carepath.repository.PortalVisitRepository;
import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.VisitNesting;
import com.carepath.web.dto.DisputeVisitRequest;
import com.carepath.web.dto.PortalReview;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A patient confirms or reports one of their visits, once per version (REV-4). The visit is found
 * among the ones the account can read, so anything else is the same 404. A review spends from the
 * same allowance as a read, before the transaction starts (see {@link PortalVisitService}).
 */
@Service
public class PortalReviewService {

    private final PortalVisitService reads;
    private final PortalVisitRepository visits;
    private final PortalReviewRepository reviews;
    private final AccessLogWriter accessLog;
    private final TransactionTemplate transaction;

    public PortalReviewService(PortalVisitService reads, PortalVisitRepository visits, PortalReviewRepository reviews,
                               AccessLogWriter accessLog, PlatformTransactionManager transactionManager) {
        this.reads = reads;
        this.visits = visits;
        this.reviews = reviews;
        this.accessLog = accessLog;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @PreAuthorize("hasRole('PATIENT')")
    public PortalReview confirm(long accountId, long visitId) {
        reads.spendOneRead(accountId);
        return write(accountId, visitId, ReviewState.CONFIRMED, null, null);
    }

    @PreAuthorize("hasRole('PATIENT')")
    public PortalReview dispute(long accountId, long visitId, DisputeVisitRequest request) {
        reads.spendOneRead(accountId);
        String detail = words(request.detail());
        if (request.reason() == DisputeReason.OTHER && detail == null) {
            throw new DomainException(DomainError.DISPUTE_DETAIL_REQUIRED);
        }
        return write(accountId, visitId, ReviewState.DISPUTED, request.reason(), detail);
    }

    private PortalReview write(long accountId, long visitId, ReviewState state, DisputeReason reason, String detail) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        return transaction.execute(tx -> {
            PortalVisitRow visit = reviewable(accountId, visitId);
            int written = reviews.insert(visit.getFacilityId(), visit.getId(), state.name(),
                    reason == null ? null : reason.name(), detail, accountId, now);
            if (written == 0) {
                throw new DomainException(DomainError.VISIT_ALREADY_REVIEWED);
            }
            accessLog.recordPatientAccess(state == ReviewState.CONFIRMED
                            ? AuditAction.PATIENT_REVIEW_CONFIRMED : AuditAction.PATIENT_REVIEW_DISPUTED,
                    accountId, List.of(new ClinicFile(visit.getFacilityId(), visit.getPatientId(),
                            visit.getPersonId())));
            return new PortalReview(state, reason, detail, now, List.of());
        });
    }

    /**
     * The row with this id, if it can be reviewed. A visit and its corrections are versions of one
     * visit, and only the current one can be reviewed; a correction that lands in the same instant
     * is not locked against. A withdrawn version is no longer one of them.
     */
    private PortalVisitRow reviewable(long accountId, long visitId) {
        List<PortalVisitRow> standing = visits.findVisible(accountId).stream()
                .filter(row -> !row.isWithdrawn())
                .toList();
        return VisitNesting.nest(standing, PortalVisitService.SHAPE, Versions::new).stream()
                .filter(versions -> versions.contains(visitId))
                .findFirst()
                .map(versions -> {
                    PortalVisitRow current = versions.current();
                    if (current.getId() != visitId) {
                        throw new DomainException(DomainError.VISIT_CHANGED);
                    }
                    return current;
                })
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
    }

    /** One visit and its corrections, oldest first. */
    private record Versions(PortalVisitRow visit, List<PortalVisitRow> corrections) {

        boolean contains(long id) {
            return visit.getId() == id || corrections.stream().anyMatch(c -> c.getId() == id);
        }

        /** Which version is current: the last correction, else the visit itself. */
        PortalVisitRow current() {
            return corrections.isEmpty() ? visit : corrections.getLast();
        }
    }

    /** The patient's words without the space around them, or null when there are none. */
    private static String words(String typed) {
        return typed == null || typed.isBlank() ? null : typed.strip();
    }
}
