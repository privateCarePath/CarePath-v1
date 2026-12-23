package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.review.VisitReviewResponse;

/** The bound clinic's answers to reports. Tenant-scoped and append-only. */
public interface VisitReviewResponseRepository extends TenantScopedRepository<VisitReviewResponse, Long> {

    /** Oldest first. */
    List<VisitReviewResponse> findByVisitReviewIdInOrderByCreatedAtAscIdAsc(Collection<Long> reviewIds);
}
