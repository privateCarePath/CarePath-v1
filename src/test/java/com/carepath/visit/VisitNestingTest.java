package com.carepath.visit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.carepath.web.dto.Amendment;
import com.carepath.web.dto.VisitResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** VIS-R8, clinician side: corrections nest under the visit they correct. */
class VisitNestingTest {

    private static final OffsetDateTime T0 = OffsetDateTime.parse("2026-12-01T10:00:00Z");
    private static final VisitViews.Names NO_NAMES = new VisitViews.Names(Map.of(), Map.of());

    @Test
    void amendments_nestUnderTheOriginal_oldestFirst() {
        Visit original = visit(1, null, 0);
        Visit second = visit(3, 1L, 20);
        Visit first = visit(2, 1L, 10);

        List<VisitResponse> nested = nest(List.of(second, first, original), NO_NAMES);

        assertThat(nested).extracting(VisitResponse::id).containsExactly(1L);
        assertThat(nested.get(0).amendments()).extracting(Amendment::id).containsExactly(2L, 3L);
    }

    @Test
    void aChainOfAmendments_flattensUnderTheOriginal() {
        Visit original = visit(1, null, 0);
        Visit correction = visit(2, 1L, 10);
        Visit correctionOfTheCorrection = visit(3, 2L, 20);

        List<VisitResponse> nested = nest(
                List.of(correctionOfTheCorrection, correction, original), NO_NAMES);

        assertThat(nested).extracting(VisitResponse::id).containsExactly(1L);
        assertThat(nested.get(0).amendments()).extracting(Amendment::id).containsExactly(2L, 3L);
    }

    @Test
    void anAmendmentWhoseTargetIsAbsent_isTopLevel() {
        Visit orphan = visit(5, 4L, 10);
        Visit other = visit(6, null, 0);

        List<VisitResponse> nested = nest(List.of(orphan, other), NO_NAMES);

        assertThat(nested).extracting(VisitResponse::id).containsExactly(5L, 6L);
        assertThat(nested.get(0).amendsVisitId()).isEqualTo(4L);
    }

    @Test
    void topLevelOrder_isKept() {
        Visit newer = visit(2, null, 10);
        Visit older = visit(1, null, 0);

        assertThat(nest(List.of(newer, older), NO_NAMES))
                .extracting(VisitResponse::id).containsExactly(2L, 1L);
    }

    private static List<VisitResponse> nest(List<Visit> newestFirst, VisitViews.Names names) {
        return VisitNesting.nest(newestFirst, VisitViews.SHAPE, (visit, corrections) -> VisitViews.response(visit,
                corrections.stream().map(v -> VisitViews.amendment(v, names)).toList(), names));
    }

    private static Visit visit(long id, Long amends, int createdMinutesAfter) {
        Visit visit = new Visit();
        ReflectionTestUtils.setField(visit, "id", id);
        ReflectionTestUtils.setField(visit, "createdAt", T0.plusMinutes(createdMinutesAfter));
        visit.setPatientId(100L);
        visit.setDoctorId(200L);
        visit.setVisitDatetime(T0);
        visit.setDiagnosis("Flu");
        if (amends != null) {
            visit.setAmendsVisitId(amends);
            visit.setAmendmentReason("Correction");
        }
        return visit;
    }
}
