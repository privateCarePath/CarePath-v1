package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/visits/{id}/void} and {@code .../dispute/withdraw} (ADMIN): why the
 * visit is retired. The visit is hidden from the history but never deleted. The patient reads the
 * reason of a reported one, so, like {@link AnswerDisputeRequest}, it is stripped before it is checked.
 */
public record VoidVisitRequest(@NotBlank @Size(max = 1000) String reason) {

    public VoidVisitRequest {
        reason = reason == null ? null : reason.strip();
    }

    @Override
    public String toString() {
        return "VoidVisitRequest[]";
    }
}
