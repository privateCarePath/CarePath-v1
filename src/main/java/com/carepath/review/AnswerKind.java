package com.carepath.review;

/** How the clinic answered a report (REV-5). Stored by name in {@code visit_review_response.kind}. */
public enum AnswerKind {
    REPLY,
    /** The visit was corrected; the words are the correction's reason. */
    CORRECTION,
    /** The reported version was voided; the words are the void's reason. */
    WITHDRAWAL
}
