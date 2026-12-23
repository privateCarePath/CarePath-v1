package com.carepath.visit;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import com.carepath.repository.VisitRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;

/**
 * Walks a visit and its corrections, the versions of one visit (REV-1). The walks follow every link,
 * voided ones included, so nothing behind a voided version is missed.
 */
public final class VisitVersions {

    private VisitVersions() {
    }

    /** Every correction of this visit, at any depth, in id order. */
    static Set<Long> corrections(VisitRepository visits, long visitId) {
        Set<Long> all = new TreeSet<>();
        Set<Long> level = Set.of(visitId);
        while (!level.isEmpty()) {
            Set<Long> next = new HashSet<>();
            for (Visit correction : visits.findByAmendsVisitIdIn(level)) {
                if (all.add(correction.getId())) {
                    next.add(correction.getId());
                }
            }
            level = next;
        }
        return all;
    }

    /** All the versions of the visit this row belongs to: the first one and every correction of it, in id order. */
    public static Set<Long> family(VisitRepository visits, Visit version) {
        Visit first = version;
        while (first.getAmendsVisitId() != null) {
            first = visits.findById(first.getAmendsVisitId())
                    .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
        }
        Set<Long> all = corrections(visits, first.getId());
        all.add(first.getId());
        return all;
    }
}
