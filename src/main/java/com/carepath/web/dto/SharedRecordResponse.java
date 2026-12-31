package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.allergy.AllergyState;
import com.carepath.review.DisputeReason;

/**
 * What a patient shared with this doctor from other clinics (SHR-6), one part for each clinic, by name. It carries no ids,
 * nothing about the patient, and nothing that says whether a clinic was left out. Never printed.
 */
public record SharedRecordResponse(OffsetDateTime until, List<Clinic> clinics) {

    /** {@code visits} are newest first, each with its corrections, oldest first. */
    public record Clinic(String clinic, Allergies allergies, List<Visit> visits) {
        @Override
        public String toString() {
            return "Clinic[]";
        }
    }

    /**
     * @param state       says it in one word, so that no reader works it out from an empty list
     * @param noneKnownAt when they were asked and knew of none; only with that state
     */
    public record Allergies(AllergyState state, List<Line> lines, OffsetDateTime noneKnownAt) {
        @Override
        public String toString() {
            return "Allergies[]";
        }
    }

    public record Line(String substance, String reaction, OffsetDateTime recordedAt) {
        @Override
        public String toString() {
            return "Line[]";
        }
    }

    /**
     * @param correctionReason only when it corrects a visit that was withdrawn
     * @param report           only when the patient says that this version is wrong
     */
    public record Visit(String doctorName, String doctorSpecialty, String departmentName, OffsetDateTime visitDatetime,
                        String diagnosis, String notes, String correctionReason, OffsetDateTime createdAt,
                        List<Correction> corrections, Report report) {
        @Override
        public String toString() {
            return "Visit[]";
        }
    }

    public record Correction(String doctorName, String doctorSpecialty, String diagnosis, String notes, String reason,
                             OffsetDateTime createdAt, Report report) {
        @Override
        public String toString() {
            return "Correction[]";
        }
    }

    /** What the patient said is wrong, and the clinic's answers, oldest first. */
    public record Report(DisputeReason reason, String detail, OffsetDateTime reportedAt, List<PortalAnswer> answers) {
        @Override
        public String toString() {
            return "Report[]";
        }
    }

    @Override
    public String toString() {
        return "SharedRecordResponse[]";
    }
}
