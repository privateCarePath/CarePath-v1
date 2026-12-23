package com.carepath.portal;

import java.time.LocalDate;
import java.util.List;

import com.carepath.web.dto.PortalVisitResponse;

/**
 * Everything the patient's PDF shows. The visits are newest first, with their notes, and none of them is
 * withdrawn. The name and the birth date are null when the clinic's file has none.
 */
public record PortalHistory(String patientName, LocalDate birthDate, int clinics, List<PortalVisitResponse> visits) {

    @Override
    public String toString() {
        return "PortalHistory[visits=" + visits.size() + "]";
    }
}
