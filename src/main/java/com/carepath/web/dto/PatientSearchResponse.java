package com.carepath.web.dto;

import java.util.List;

/** Search results, capped; {@code truncated} says more matched than are shown. */
public record PatientSearchResponse(List<PatientSummary> items, boolean truncated) {
}
