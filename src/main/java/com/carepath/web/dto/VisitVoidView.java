package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** Why and when a visit version in the history was voided. */
public record VisitVoidView(String reason, OffsetDateTime voidedAt) {

    @Override
    public String toString() {
        return "VisitVoidView[]";
    }
}
