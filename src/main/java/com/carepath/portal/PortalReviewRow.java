package com.carepath.portal;

import java.time.Instant;

import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;

/** One review as the portal reads it. */
public interface PortalReviewRow {

    Long getVisitId();

    ReviewState getState();

    DisputeReason getReason();

    String getDetail();

    Instant getReviewedAt();
}
