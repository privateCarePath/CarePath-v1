package com.carepath.web.dto;

import com.carepath.review.DisputeReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A patient's report of a visit. {@code detail} is their own words, needed only for {@code OTHER}. */
public record DisputeVisitRequest(@NotNull DisputeReason reason, @Size(max = 1000) String detail) {

    @Override
    public String toString() {
        return "DisputeVisitRequest[reason=" + reason + "]";
    }
}
