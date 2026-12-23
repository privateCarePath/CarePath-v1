package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/visits/{id}/dispute/responses}: the clinic's reply, which the patient reads.
 * The space around it is dropped before it is checked, so words that are only whitespace of any kind
 * are refused; the database check only knows spaces.
 */
public record AnswerDisputeRequest(@NotBlank @Size(max = 1000) String body) {

    public AnswerDisputeRequest {
        body = body == null ? null : body.strip();
    }

    @Override
    public String toString() {
        return "AnswerDisputeRequest[]";
    }
}
