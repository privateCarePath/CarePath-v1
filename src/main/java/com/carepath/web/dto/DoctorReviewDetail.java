package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.licence.LicenceState;
import com.carepath.licence.LicenceStatus;
import com.carepath.licence.Syndicate;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One licence request as the operator's page shows it: who sent it, the same number elsewhere, and
 * everything this login sent and was answered, newest first. The history names no operator.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DoctorReviewDetail(long id,
                                 LicenceState state,
                                 String fullName,
                                 String email,
                                 String specialty,
                                 Clinic clinic,
                                 Syndicate syndicate,
                                 String number,
                                 OffsetDateTime sentAt,
                                 OffsetDateTime decidedAt,
                                 String reason,
                                 List<SameNumber> sameNumber,
                                 List<HistoryEntry> history) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Clinic(long id, String name, String phone, String status) {
    }

    /** Another login that sent this number, and where that request stands. */
    public record SameNumber(long id, String fullName, String clinicName, LicenceStatus status) {

        @Override
        public String toString() {
            return "SameNumber[id=" + id + "]";
        }
    }

    /** {@code SENT}, or a decision ({@code DOCTOR_VERIFY}, {@code DOCTOR_REJECT}, {@code DOCTOR_WITHDRAW}). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryEntry(String action, OffsetDateTime at, Syndicate syndicate, String number, String reason) {

        @Override
        public String toString() {
            return "HistoryEntry[action=" + action + ", at=" + at + "]";
        }
    }

    @Override
    public String toString() {
        return "DoctorReviewDetail[id=" + id + ", state=" + state + "]";
    }
}
