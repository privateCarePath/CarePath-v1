package com.carepath.allergy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * What a patient's rows say now: the one place that decides it, for the staff pages and the portal alike.
 *
 * <p>A standing allergy always wins. "None known" counts only while no allergy was written after it: once one
 * was, it stays outdated even when that allergy is removed, because the answer was given before anybody
 * thought of it (ALG-6, ALG-7). Ids give the order, as they do for corrections of visits.
 *
 * @param allergies the standing ones, oldest first
 * @param noneKnown the answer that counts, or null
 * @param earlier   everything else, newest first
 */
public record AllergyPicture<T>(AllergyState state, List<T> allergies, T noneKnown, List<Past<T>> earlier) {

    public record Past<T>(T row, AllergyEnding ending) {
    }

    /** How to read a row. {@code ended} is null for a row that nothing ended. */
    public record Shape<T>(ToLongFunction<T> id, Function<T, AllergyKind> kind, Function<T, AllergyEnding> ended) {
    }

    public static <T> AllergyPicture<T> of(Collection<T> rows, Shape<T> shape) {
        List<T> sorted = rows.stream().sorted(Comparator.comparingLong(shape.id())).toList();
        List<T> allergies = sorted.stream()
                .filter(row -> shape.kind().apply(row) == AllergyKind.ALLERGY && shape.ended().apply(row) == null)
                .toList();
        T noneKnown = allergies.isEmpty() ? answerSinceTheLastAllergy(sorted, shape) : null;

        List<Past<T>> earlier = new ArrayList<>();
        for (T row : sorted.reversed()) {
            AllergyEnding ended = shape.ended().apply(row);
            if (ended != null) {
                earlier.add(new Past<>(row, ended));
            } else if (shape.kind().apply(row) == AllergyKind.NONE_KNOWN && row != noneKnown) {
                earlier.add(new Past<>(row, AllergyEnding.OUTDATED));
            }
        }
        AllergyState state = !allergies.isEmpty() ? AllergyState.LISTED
                : noneKnown != null ? AllergyState.NONE_KNOWN : AllergyState.NOT_RECORDED;
        return new AllergyPicture<>(state, allergies, noneKnown, List.copyOf(earlier));
    }

    /** The newest "none known" that nobody removed, if no allergy, removed ones included, came after it. */
    private static <T> T answerSinceTheLastAllergy(List<T> sorted, Shape<T> shape) {
        for (T row : sorted.reversed()) {
            if (shape.kind().apply(row) == AllergyKind.ALLERGY) {
                return null;
            }
            if (shape.ended().apply(row) == null) {
                return row;
            }
        }
        return null;
    }
}
