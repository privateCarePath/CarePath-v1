package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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

    /**
     * Written by the patient the visit belongs to now. After a wrong link is undone (EMG-4) the visit is no
     * longer the writer's: their report stays for the record, but nobody answers it or acts on it.
     */
    String CURRENT = "exists (select 1 from Visit v join Patient h on h.id = v.patientId "
            + "left join Patient m on m.id = h.mainPatientId "
            + "join PatientAccount c on c.personId = coalesce(m.personId, h.personId) "
            + "where v.id = r.visitId and c.id = r.createdByAccountId)";

    String AFTER = "and (r.createdAt, r.id) < (:at, :id) order by r.createdAt desc, r.id desc";

    /** The report on this version by the patient it belongs to, if they made one. */
    @Query("select r from VisitReview r where r.visitId = :visitId and " + REPORTED + " and " + CURRENT)
    Optional<VisitReview> findReport(@Param("visitId") long visitId);

    /** Whether this person, as a patient, reported one of these versions, whoever they belong to now. */
    @Query("select count(r) > 0 from VisitReview r join PatientAccount c on c.id = r.createdByAccountId "
            + "where r.visitId in :visitIds and " + REPORTED + " and c.personId = :personId")
    boolean existsReportBy(@Param("personId") Long personId, @Param("visitIds") Collection<Long> visitIds);

    List<VisitReview> findByVisitIdIn(Collection<Long> visitIds);

    /** Which of the reviews of these versions are by the patient the visit belongs to, by id. */
    @Query("select r.id from VisitReview r where r.visitId in :visitIds and " + CURRENT)
    Set<Long> findCurrentIds(@Param("visitIds") Collection<Long> visitIds);

    /** The reports on these visit versions that nobody answered, by id. */
    @Query("select r.id from VisitReview r where r.visitId in :visitIds and " + REPORTED + " and " + UNANSWERED)
    Set<Long> findUnansweredIds(@Param("visitIds") Collection<Long> visitIds);

    /** The reports on these visit versions that wait for an answer. */
    @Query("select r from VisitReview r where r.visitId in :visitIds and " + REPORTED + " and " + UNANSWERED
            + " and " + CURRENT)
    List<VisitReview> findWaiting(@Param("visitIds") Collection<Long> visitIds);

    /** How many reports wait for an answer. */
    @Query("select count(r) from VisitReview r where " + REPORTED + " and " + UNANSWERED + " and " + CURRENT)
    long countUnanswered();

    /** The reports that come after {@code (at, id)}, newest first. */
    @Query("select r from VisitReview r where " + REPORTED + " " + AFTER)
    List<VisitReview> findReportsAfter(@Param("at") OffsetDateTime at, @Param("id") long id, Pageable limit);

    /**
     * The same, only those that wait for an answer. A query of its own: with an "all or unanswered" parameter
     * Postgres reads every clinic's answers.
     */
    @Query("select r from VisitReview r where " + REPORTED + " and " + UNANSWERED + " and " + CURRENT
            + " " + AFTER)
    List<VisitReview> findUnansweredAfter(@Param("at") OffsetDateTime at, @Param("id") long id, Pageable limit);
}
