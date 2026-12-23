package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;

/** The patient's review of a visit and the clinic's answers, oldest first. */
public record PortalReview(ReviewState state, DisputeReason reason, String detail, OffsetDateTime reviewedAt,
                           List<PortalAnswer> answers) {

    @Override
    public String toString() {
        return "PortalReview[state=" + state + "]";
    }
}
