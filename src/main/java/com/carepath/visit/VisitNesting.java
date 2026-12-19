package com.carepath.visit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.carepath.web.dto.Amendment;
import com.carepath.web.dto.VisitResponse;

/**
 * Shapes a flat history into visits with their corrections (VIS-R8, clinician
 * side; legacy {@code VisitService.nest}).
 *
 * <p>A correction nests under the visit it corrects when that visit is present.
 * When it is not (its target was voided), the correction is shown on its own,
 * never dropped: nothing readable is lost. A correction of a correction is
 * flattened under the original visit, oldest correction first.
 */
final class VisitNesting {

    private VisitNesting() {
    }

    /** {@code newestFirst} keeps its order for the top-level visits. */
    static List<VisitResponse> nest(List<Visit> newestFirst, VisitViews.Names names) {
        Set<Long> present = newestFirst.stream().map(Visit::getId).collect(Collectors.toSet());
        Map<Long, List<Visit>> childrenByParent = new HashMap<>();
        List<Visit> topLevel = new ArrayList<>();
        for (Visit visit : newestFirst) {
            Long parent = visit.getAmendsVisitId();
            if (parent != null && present.contains(parent)) {
                childrenByParent.computeIfAbsent(parent, k -> new ArrayList<>()).add(visit);
            } else {
                topLevel.add(visit);
            }
        }
        List<VisitResponse> result = new ArrayList<>(topLevel.size());
        for (Visit visit : topLevel) {
            List<Amendment> amendments = corrections(visit.getId(), childrenByParent).stream()
                    .map(v -> VisitViews.amendment(v, names))
                    .toList();
            result.add(VisitViews.response(visit, amendments, names));
        }
        return result;
    }

    /** Every correction in {@code rootId}'s chain, oldest first. */
    private static List<Visit> corrections(Long rootId, Map<Long, List<Visit>> childrenByParent) {
        List<Visit> flat = new ArrayList<>();
        Deque<Long> pending = new ArrayDeque<>();
        pending.push(rootId);
        while (!pending.isEmpty()) {
            for (Visit child : childrenByParent.getOrDefault(pending.pop(), List.of())) {
                flat.add(child);
                pending.push(child.getId());
            }
        }
        flat.sort(Comparator.comparing(Visit::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Visit::getId));
        return flat;
    }
}
