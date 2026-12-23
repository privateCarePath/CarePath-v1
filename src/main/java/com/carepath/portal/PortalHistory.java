package com.carepath.portal;

import java.time.LocalDate;
import java.util.List;

import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;

/**
 * Everything the patient's PDF shows. The visits are newest first, with their notes, and none of them is
 * withdrawn. The name and the birth date are null when the clinic's file has none.
 */
public record PortalHistory(String patientName, LocalDate birthDate, int clinics, List<PortalVisitResponse> visits) {

    /** How much there is to print, which decides the time and memory it takes. */
    long characters() {
        long sum = 0;
        for (PortalVisitResponse visit : visits) {
            sum += length(visit.diagnosis()) + length(visit.notes()) + length(visit.correctionReason())
                    + characters(visit.review());
            for (PortalCorrection correction : visit.corrections()) {
                sum += length(correction.diagnosis()) + length(correction.notes()) + length(correction.reason())
                        + characters(correction.review());
            }
        }
        return sum;
    }

    private static long characters(PortalReview review) {
        return review == null ? 0
                : length(review.detail()) + review.answers().stream().mapToLong(a -> length(a.body())).sum();
    }

    private static long length(String text) {
        return text == null ? 0 : text.length();
    }

    @Override
    public String toString() {
        return "PortalHistory[visits=" + visits.size() + "]";
    }
}
