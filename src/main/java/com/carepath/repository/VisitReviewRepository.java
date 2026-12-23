package com.carepath.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.carepath.review.ReviewState;
import com.carepath.review.VisitReview;

/** Patients' reviews of the bound clinic's visits. Tenant-scoped, and only read here. */
public interface VisitReviewRepository extends TenantScopedRepository<VisitReview, Long> {

    Optional<VisitReview> findByVisitIdAndState(Long visitId, ReviewState state);

    List<VisitReview> findByVisitIdIn(Collection<Long> visitIds);
}
