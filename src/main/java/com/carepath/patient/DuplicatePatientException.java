package com.carepath.patient;

import java.util.List;

import com.carepath.service.DomainError;
import com.carepath.web.dto.PatientSummary;

/**
 * A registration that matches an existing patient: {@code PATIENT_EXISTS} with the
 * one {@code match}, or {@code POSSIBLE_DUPLICATE} with up to five {@code candidates}.
 */
public class DuplicatePatientException extends RuntimeException {

    private final DomainError error;
    private final transient PatientSummary match;
    private final transient List<PatientSummary> candidates;

    private DuplicatePatientException(DomainError error, PatientSummary match, List<PatientSummary> candidates) {
        super(error.name());
        this.error = error;
        this.match = match;
        this.candidates = candidates;
    }

    public static DuplicatePatientException exists(PatientSummary match) {
        return new DuplicatePatientException(DomainError.PATIENT_EXISTS, match, null);
    }

    public static DuplicatePatientException possible(List<PatientSummary> candidates) {
        return new DuplicatePatientException(DomainError.POSSIBLE_DUPLICATE, null, List.copyOf(candidates));
    }

    public DomainError error() {
        return error;
    }

    public PatientSummary match() {
        return match;
    }

    public List<PatientSummary> candidates() {
        return candidates;
    }

    /** The ids of the patients this refusal shows the desk: the match, or every candidate. */
    public List<Long> shownIds() {
        return match != null ? List.of(match.id()) : candidates.stream().map(PatientSummary::id).toList();
    }
}
