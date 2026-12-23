package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;

/**
 * What the patient said about a visit version, with the clinic's answers, oldest first.
 *
 * @param linkUndone whether another patient wrote it, while the file was linked to theirs by mistake
 */
public record VisitReviewView(
        ReviewState state,
        DisputeReason reason,
        String detail,
        OffsetDateTime reviewedAt,
        List<DisputeAnswerView> answers,
        boolean linkUndone) {

    /** The state only: the patient's words never reach a log line. */
    @Override
    public String toString() {
        return "VisitReviewView[state=" + state + "]";
    }
}
