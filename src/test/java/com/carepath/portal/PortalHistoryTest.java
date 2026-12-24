package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;

import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;
import org.junit.jupiter.api.Test;

/**
 * Which histories are printed. Printing one that needs more memory than the server has stops it for every
 * clinic, and pages, not characters, are what cost memory.
 */
class PortalHistoryTest {

    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-22T23:30:00Z");
    private static final int VISITS = 100;
    private static final String SENTENCE =
            "المريض وصل الساعة 14:10 وعنده ألم 7/10 في الذراع. أخذ Paracetamol 500mg (قرصين).\n";

    @Test
    void aMillionCharacters_fit_andOneMoreDoesNot() {
        assertThat(ofNotes("x".repeat(10_000)).fitsInOneFile()).isTrue();
        assertThat(new PortalHistory(null, null, 1, List.of(visit("x".repeat(1_000_001), null))).fitsInOneFile())
                .isFalse();
    }

    @Test
    void ordinaryNotes_fitUpToHundredsOfPages() {
        assertThat(ofNotes(SENTENCE.repeat(9_000 / SENTENCE.length())).fitsInOneFile()).isTrue();
    }

    /** A million characters of these are more than ten thousand pages. */
    @Test
    void notesOfLineBreaks_areRefused() {
        assertThat(ofNotes("ا\n".repeat(4_950)).fitsInOneFile()).isFalse();
        for (String lineBreak : List.of("\n", "\r", "\u000B", "\f", "\u0085", "\u2028", "\u2029")) {
            assertThat(ofNotes(lineBreak.repeat(9_900)).fitsInOneFile()).isFalse();
        }
    }

    /** Each switch between Arabic and Latin letters is laid out on its own. */
    @Test
    void lettersInTurnFromBothScripts_areRefused() {
        assertThat(ofNotes("اa".repeat(4_950)).fitsInOneFile()).isFalse();
    }

    @Test
    void veryManyShortVisits_areRefused() {
        assertThat(copies(5_000, visit(null, null)).fitsInOneFile()).isTrue();
        assertThat(copies(50_000, visit(null, null)).fitsInOneFile()).isFalse();
    }

    /** What the patient and the clinic wrote about a visit is printed too. */
    @Test
    void reportsAndAnswers_count() {
        PortalReview review = new PortalReview(ReviewState.DISPUTED, DisputeReason.OTHER, "\n".repeat(900), AT,
                List.of(new PortalAnswer("REPLY", "\n".repeat(900), AT)));
        assertThat(copies(VISITS, visit("Rest", review)).fitsInOneFile()).isFalse();
    }

    private static PortalHistory ofNotes(String notes) {
        return copies(VISITS, visit(notes, null));
    }

    private static PortalHistory copies(int count, PortalVisitResponse visit) {
        return new PortalHistory("Mona Ali", null, 1, Collections.nCopies(count, visit));
    }

    private static PortalVisitResponse visit(String notes, PortalReview review) {
        return new PortalVisitResponse(8, "Nile Clinic", "Dr Omar", null, null, AT, null, notes != null, notes,
                null, AT, List.of(), review, false, false);
    }
}
