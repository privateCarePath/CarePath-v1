package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.carepath.review.ReviewState;
import com.carepath.review.VisitReview;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Patients' reviews of the bound clinic's visits. Tenant-scoped, and only read here. */
public interface VisitReviewRepository extends TenantScopedRepository<VisitReview, Long> {

    /** A report, as a literal: with a parameter Postgres can't use the index on reports alone. */
    String REPORTED = "r.state = com.carepath.review.ReviewState.DISPUTED";

    /**
     * The one meaning of "unanswered" (REV-5): no answer, or only answers of corrections that were
     * voided since.
     */
    String UNANSWERED = "not exists (select 1 from VisitReviewResponse a where a.visitReviewId = r.id "
            + "and (a.kind <> com.carepath.review.AnswerKind.CORRECTION "
            + "or not exists (select 1 from VoidedVisit w where w.visitId = a.correctionVisitId)))";

    String AFTER = "and (r.createdAt, r.id) < (:at, :id) order by r.createdAt desc, r.id desc";

    Optional<VisitReview> findByVisitIdAndState(Long visitId, ReviewState state);

    List<VisitReview> findByVisitIdIn(Collection<Long> visitIds);

    /** The unanswered reports on these visit versions. */
    @Query("select r from VisitReview r where r.visitId in :visitIds and " + REPORTED + " and " + UNANSWERED)
    List<VisitReview> findUnanswered(@Param("visitIds") Collection<Long> visitIds);

    @Query("select count(r) from VisitReview r where " + REPORTED + " and " + UNANSWERED)
    long countUnanswered();

    /** The reports that come after {@code (at, id)}, newest first. */
    @Query("select r from VisitReview r where " + REPORTED + " " + AFTER)
    List<VisitReview> findReportsAfter(@Param("at") OffsetDateTime at, @Param("id") long id, Pageable limit);

    /**
     * The same, only the unanswered ones. A query of its own: with an "all or unanswered" parameter
     * Postgres reads every clinic's answers.
     */
    @Query("select r from VisitReview r where " + REPORTED + " and " + UNANSWERED + " " + AFTER)
    List<VisitReview> findUnansweredAfter(@Param("at") OffsetDateTime at, @Param("id") long id, Pageable limit);
}
