package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.review.AnswerKind;

/** One answer to a report, as staff see it: with who wrote it, unlike the patient's {@link PortalAnswer}. */
public record DisputeAnswerView(long id, AnswerKind kind, String body, String authorName, OffsetDateTime createdAt) {

    @Override
    public String toString() {
        return "DisputeAnswerView[id=" + id + ", kind=" + kind + "]";
    }
}
