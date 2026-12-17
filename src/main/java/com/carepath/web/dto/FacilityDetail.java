package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.service.FirstAdminStatus;

/**
 * One clinic as the platform's review page shows it: the summary, the first admin
 * and the platform's decisions on it, newest first. The history names no platform
 * admin: the console shows what was decided, not by whom.
 */
public record FacilityDetail(FacilityReviewSummary facility, FirstAdmin firstAdmin, List<HistoryEntry> history) {

    /** The facility's first admin, or null when it has none. */
    public record FirstAdmin(String fullName, String email, FirstAdminStatus status, OffsetDateTime inviteExpiresAt) {

        @Override
        public String toString() {
            return "FirstAdmin[status=" + status + "]";
        }
    }

    public record HistoryEntry(String action, OffsetDateTime at, String reason) {
    }
}
