package com.carepath.visit;

import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Shapes a flat history into visits with their corrections, the same way for the clinic (VIS-R8)
 * and for the patient's portal (POR-10).
 *
 * <p>A correction nests under the visit it corrects when that visit is present.
 * When it is not (its target was voided), the correction is shown on its own,
 * never dropped: nothing readable is lost. A correction of a correction is
 * flattened under the original visit, oldest correction first.
 */
public final class VisitNesting {

    private VisitNesting() {
    }

    /** Where a row keeps its id, the id of the visit it corrects (null for a visit) and when it was written. */
    public record Shape<T>(Function<T, Long> id, Function<T, Long> amends, Function<T, OffsetDateTime> createdAt) {
    }

    /** {@code newestFirst} keeps its order for the top-level visits; {@code view} gets each with its corrections. */
    public static <T, R> List<R> nest(List<T> newestFirst, Shape<T> shape, BiFunction<T, List<T>, R> view) {
        Set<Long> present = newestFirst.stream().map(shape.id()).collect(Collectors.toSet());
        Map<Long, List<T>> childrenByParent = new HashMap<>();
        List<T> topLevel = new ArrayList<>();
        for (T visit : newestFirst) {
            Long parent = shape.amends().apply(visit);
            if (parent != null && present.contains(parent)) {
                childrenByParent.computeIfAbsent(parent, k -> new ArrayList<>()).add(visit);
            } else {
                topLevel.add(visit);
            }
        }
        return topLevel.stream()
                .map(visit -> view.apply(visit, corrections(visit, shape, childrenByParent)))
                .toList();
    }

    /** Every correction in {@code root}'s chain, oldest first. */
    private static <T> List<T> corrections(T root, Shape<T> shape, Map<Long, List<T>> childrenByParent) {
        List<T> flat = new ArrayList<>();
        Deque<Long> pending = new ArrayDeque<>();
        pending.push(shape.id().apply(root));
        while (!pending.isEmpty()) {
            for (T child : childrenByParent.getOrDefault(pending.pop(), List.of())) {
                flat.add(child);
                pending.push(shape.id().apply(child));
            }
        }
        flat.sort(Comparator.comparing(shape.createdAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(shape.id()));
        return flat;
    }
}
