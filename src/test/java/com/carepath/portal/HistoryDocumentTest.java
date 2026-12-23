package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import com.carepath.pdf.OpenHtmlPdfPrinter;
import com.carepath.pdf.PdfPrinter;
import com.carepath.review.DisputeReason;
import com.carepath.review.ReviewState;
import com.carepath.support.PdfTexts;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** What stands on the page, read back from the printed file. */
class HistoryDocumentTest {

    private static final PdfPrinter PRINTER = new OpenHtmlPdfPrinter();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);
    private static final LocalDate BORN = LocalDate.of(1990, 1, 15);
    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-22T23:30:00Z");
    private static final PortalReview REPORTED = new PortalReview(ReviewState.DISPUTED,
            DisputeReason.ATTENDED_BUT_CONTENT_WRONG, "It was the left arm", AT.plusDays(1),
            List.of(new PortalAnswer("REPLY", "We checked the X-ray", AT.plusDays(2))));

    @Test
    void english_showsEachPart() {
        String text = print(mona(visit("Concussion", "Rest", null)), PdfLanguage.EN);

        assertThat(text).contains("CarePath", "Patient's copy · 24 December 2026", "Mona Ali · born 15 January 1990",
                "1 visit · 1 clinic", "23 December 2026, 01:30 · Nile Clinic · Dr Omar, Emergency", "Concussion",
                "Notes: Rest", "Visits only. Allergies, medicines and test results are not listed here.",
                "Page 1 of 1");
    }

    @Test
    void severalVisits_areCounted() {
        PortalVisitResponse visit = visit("Concussion", "Rest", null);

        assertThat(print(new PortalHistory("Mona Ali", BORN, 2, List.of(visit, visit, visit)), PdfLanguage.EN))
                .contains("3 visits · 2 clinics");
    }

    @Test
    void arabic_isRightToLeft_withArabicLabels() {
        PortalHistory history = mona(visit("Concussion", "Rest", null));
        Element root = page(history, PdfLanguage.AR).getDocumentElement();

        assertThat(root.getAttribute("dir")).isEqualTo("rtl");
        assertThat(root.getAttribute("lang")).isEqualTo("ar");
        assertThat(print(history, PdfLanguage.AR)).contains("نسخة المريض", "مواليد", "عدد الزيارات", "ملاحظات",
                "ديسمبر", "01:30", "الحساسية والأدوية").doesNotContain("Notes", "December");
    }

    @Test
    void aReportedVersion_isPrintedInFull_withBothSides() {
        assertThat(print(mona(visit("Concussion", "Rest", REPORTED)), PdfLanguage.EN)).containsSubsequence(
                "Concussion", "Rest", "The patient reported a problem with this visit",
                "I was there, but what's written is wrong", "It was the left arm",
                "The clinic answered · 25 December 2026, 01:30", "We checked the X-ray");
    }

    @Test
    void aReportOnACorrection_sitsUnderThatCorrection() {
        PortalCorrection correction = new PortalCorrection(9, "Dr Salma", "Chest", "Fracture", true, "Cast",
                "X-ray came back", AT.plusDays(1), REPORTED);

        assertThat(print(mona(visit("Concussion", "Rest", null, correction)), PdfLanguage.EN)).containsSubsequence(
                "Concussion", "Rest", "Corrected · 24 December 2026, 01:30 · Dr Salma, Chest", "Fracture", "Cast",
                "Reason for the correction: X-ray came back", "The patient reported a problem with this visit");
    }

    @Test
    void anAnswerWithoutText_showsItsDate() {
        PortalReview review = new PortalReview(ReviewState.DISPUTED, DisputeReason.NOT_THIS_DOCTOR, null, AT,
                List.of(new PortalAnswer("CORRECTION", null, AT.plusDays(2))));

        assertThat(print(mona(visit("Concussion", "Rest", review)), PdfLanguage.EN))
                .contains("The clinic answered · 25 December 2026, 01:30").doesNotContain("null");
    }

    /** A mark on some would put the others in doubt. */
    @Test
    void aConfirmedVisit_hasNoMark() {
        PortalReview confirmed = new PortalReview(ReviewState.CONFIRMED, null, null, AT, List.of());

        assertThat(print(mona(visit("Concussion", "Rest", confirmed)), PdfLanguage.EN))
                .isEqualTo(print(mona(visit("Concussion", "Rest", null)), PdfLanguage.EN));
    }

    /** The original was withdrawn, so its correction is a visit of its own. */
    @Test
    void aCorrectionStandingAlone_showsItsReason() {
        PortalVisitResponse alone = new PortalVisitResponse(9, "Nile Clinic", "Dr Omar", "Emergency", null, AT,
                "Fracture", true, "Cast", "X-ray came back", AT, List.of(), null, false, false);

        assertThat(print(mona(alone), PdfLanguage.EN)).contains("Reason for the correction: X-ray came back");
    }

    @Test
    void clinicText_isTextOnly() {
        String written = "<b>x</b> & <script>alert(1)</script> &amp; 😀";
        PortalHistory history = mona(visit(written, "Rest", null));
        Document page = page(history, PdfLanguage.EN);

        assertThat(print(history, PdfLanguage.EN)).contains("<b>x</b> & <script>alert(1)</script> &amp; [?]");
        assertThat(page.getElementsByTagName("b").getLength()).isZero();
        assertThat(page.getElementsByTagName("script").getLength()).isZero();
    }

    @Test
    void writtenText_keepsItsOwnDirection() {
        PortalCorrection correction = new PortalCorrection(9, "Dr Salma", "Chest", "Fracture", true, "Cast",
                "X-ray came back", AT, REPORTED);
        Document page = page(mona(visit("Concussion", "Rest", null, correction)), PdfLanguage.AR);

        for (String written : List.of("Mona Ali", "Nile Clinic", "Dr Omar", "Emergency", "Concussion", "Rest",
                "Dr Salma", "Chest", "Fracture", "Cast", "X-ray came back", "It was the left arm",
                "We checked the X-ray")) {
            assertThat(directionOf(page, written)).as(written).isEqualTo("auto");
        }
    }

    /** With {@code pre-wrap} the library drew a wrapped Arabic line's last piece over the space before it. */
    @Test
    void wrappedMixedLines_keepTheSpaceBetweenTheScripts() {
        String notes = "وعنده ألم 7/10 في الذراع ثم β-blocker حسب التعليمات. ".repeat(12);
        byte[] pdf = PRINTER.print(page(mona(visit("Concussion", notes, null)), PdfLanguage.AR), true);

        assertThat(PdfTexts.touchingScripts(pdf)).isEmpty();
    }

    @Test
    void lineBreaksInNotes_stay() {
        Document page = page(mona(visit("Concussion", "Rest\nWater", null)), PdfLanguage.EN);

        assertThat(PdfTexts.lines(PRINTER.print(page, false))).contains("Rest", "Water");
    }

    @Test
    void missingParts_leaveNoGap() {
        PortalVisitResponse bare = new PortalVisitResponse(8, "Nile Clinic", "Dr Omar", null, null, AT, null, true,
                "Rest", null, AT, List.of(), null, false, false);

        assertThat(print(new PortalHistory(null, null, 1, List.of(bare)), PdfLanguage.EN))
                .contains("· Nile Clinic · Dr Omar Notes: Rest")
                .doesNotContain("null", "born", "· ·", "Dr Omar,");
    }

    @Test
    void noVisits_saysSo() {
        assertThat(print(new PortalHistory("Mona Ali", BORN, 0, List.of()), PdfLanguage.EN))
                .contains("No visits to show yet.", "Visits only.").doesNotContain("0 visits");
    }

    @Test
    void onlyTheVisitsNumber_isInToString() {
        assertThat(mona(visit("Concussion", "Rest", null))).hasToString("PortalHistory[visits=1]");
    }

    private static PortalHistory mona(PortalVisitResponse visit) {
        return new PortalHistory("Mona Ali", BORN, 1, List.of(visit));
    }

    private static PortalVisitResponse visit(String diagnosis, String notes, PortalReview review,
                                             PortalCorrection... corrections) {
        return new PortalVisitResponse(8, "Nile Clinic", "Dr Omar", "Emergency", null, AT, diagnosis, true, notes,
                null, AT, List.of(corrections), review, false, false);
    }

    private static Document page(PortalHistory history, PdfLanguage language) {
        return HistoryDocument.of(history, language, TODAY, PRINTER::hasGlyph);
    }

    private static String print(PortalHistory history, PdfLanguage language) {
        return PdfTexts.of(PRINTER.print(page(history, language), language.rightToLeft()));
    }

    /** The {@code dir} of the innermost element that holds exactly this text. */
    private static String directionOf(Document page, String text) {
        List<String> found = new ArrayList<>();
        NodeList all = page.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if (element.getTextContent().equals(text)) {
                found.add(element.getAttribute("dir"));
            }
        }
        return found.isEmpty() ? "not found" : found.getLast();
    }
}
