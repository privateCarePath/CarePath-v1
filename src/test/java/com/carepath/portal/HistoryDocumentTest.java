package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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

    /** A sheet that comes loose still says whose it is. The first page has the name as its title. */
    @ParameterizedTest
    @EnumSource(PdfLanguage.class)
    void everyLaterPage_saysWhoseItIs(PdfLanguage language) {
        String born = language == PdfLanguage.EN ? "born 15 January 1990" : "1990";
        List<PortalVisitResponse> visits = Collections.nCopies(40, visit("Concussion", "Rest", null));
        byte[] pdf = PRINTER.print(page(new PortalHistory("Mona Ali", BORN, 1, visits), language), language.rightToLeft());

        List<String> pages = PdfTexts.ofPages(pdf);

        assertThat(pages).hasSizeGreaterThan(3).allSatisfy(page ->
                assertThat(page).containsOnlyOnce("Mona Ali").containsOnlyOnce(born));
    }

    @Test
    void aPatientWithoutANameOrBirthDate_hasLaterPagesToo() {
        List<PortalVisitResponse> visits = Collections.nCopies(40, visit("Concussion", "Rest", null));

        assertThat(print(new PortalHistory(null, null, 1, visits), PdfLanguage.EN)).contains("Page 3 of");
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
        String written = "<b>x</b> & <script>alert(1)</script> &amp; 👍";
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

    /** One direction for a whole note turned the lines in the other script around: the wrong drug came first. */
    @ParameterizedTest
    @EnumSource(PdfLanguage.class)
    void eachLine_readsInItsOwnDirection(PdfLanguage language) {
        String englishFirst = "BP 120/80\nخد Augmentin كل 12 ساعة ثم Panadol عند اللزوم";
        String arabicFirst = "الضغط كويس\nTake Augmentin with أكل then Panadol";

        for (PortalVisitResponse visit : List.of(visit("Flu", englishFirst, null), visit(englishFirst, "Rest", null),
                visit("Flu", "Rest", answered(englishFirst)))) {
            byte[] pdf = PRINTER.print(page(mona(visit), language), language.rightToLeft());
            assertThat(PdfTexts.leftOf(pdf, "Augmentin")).isGreaterThan(PdfTexts.leftOf(pdf, "Panadol"));
        }
        byte[] pdf = PRINTER.print(page(mona(visit("Flu", arabicFirst, null)), language), language.rightToLeft());
        assertThat(PdfTexts.leftOf(pdf, "Augmentin")).isLessThan(PdfTexts.leftOf(pdf, "Panadol"));
    }

    @Test
    void anEmptyLineInANote_leavesItsSpace() {
        assertThat(topOfSecond("Rest\n\nWater")).isGreaterThan(topOfSecond("Rest\nWater") + 10);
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

    /** The library stops at an empty piece of text, and one such field would cost the patient every download. */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\u200F", "\u200B\n\u200E"})
    void textWithNothingToSee_isLeftOutWithItsLabel(String nothing) {
        PortalReview review = new PortalReview(ReviewState.DISPUTED, DisputeReason.OTHER, nothing, AT,
                List.of(new PortalAnswer("REPLY", nothing, AT)));
        PortalCorrection correction = new PortalCorrection(9, nothing, nothing, nothing, true, nothing, nothing, AT,
                review);
        PortalVisitResponse visit = new PortalVisitResponse(8, nothing, nothing, nothing, null, AT, nothing, true,
                nothing, nothing, AT, List.of(correction), review, false, false);

        for (PdfLanguage language : PdfLanguage.values()) {
            assertThat(print(new PortalHistory(nothing, BORN, 1, List.of(visit)), language))
                    .contains("CarePath").doesNotContain("Notes", "ملاحظات", "Reason for", "· ·", ", ,");
        }
        assertThat(print(new PortalHistory(nothing, BORN, 1, List.of(visit)), PdfLanguage.EN))
                .contains("born 15 January 1990", "The patient reported a problem", "Something else")
                .doesNotContain("· born");
    }

    /** The reader has never seen CarePath, and "?" also stands for "suspected". */
    @Test
    void theMarkForWhatCannotBePrinted_isExplained_onlyWhenItIsThere() {
        assertThat(print(mona(visit("Flu 👍", "Rest", null)), PdfLanguage.EN))
                .contains("[?] stands for a character that couldn't be printed.");
        assertThat(print(mona(visit("Flu 👍", "Rest", null)), PdfLanguage.AR)).contains("مقدرناش نطبعه");
        assertThat(print(mona(visit("● Diabetes", "[?] typed by the doctor", null)), PdfLanguage.EN))
                .contains("● Diabetes").doesNotContain("couldn't be printed");
    }

    /** Whatever people type or paste, the file is made. */
    @Test
    void anyText_prints() {
        int[] some = {'a', '5', ' ', '\n', '\t', 0x0B, 0x85, 0xA0, 0x2028, 0x200B, 0x200E, 0x200F, 0x202E, 0x2067, 0x627,
                0x644, 0x647, 0x64F, 0x661, '(', ')', '<', '&', 0x3B2, 0x25CF, 0xF0B7, 0x1F600, 0xD800, 0xFE0F, 0xFFFF};
        Random random = new Random(61);
        List<PortalVisitResponse> visits = IntStream.range(0, 400).mapToObj(i -> {
            StringBuilder text = new StringBuilder();
            random.ints(random.nextInt(1, 40), 0, some.length).forEach(index -> text.appendCodePoint(some[index]));
            return visit(text.toString(), text.reverse().toString(), null);
        }).toList();

        for (PdfLanguage language : PdfLanguage.values()) {
            assertThat(print(new PortalHistory("Mona Ali", BORN, 1, visits), language)).contains("400");
        }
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

    private static float topOfSecond(String notes) {
        return PdfTexts.topOf(PRINTER.print(page(mona(visit("Flu", notes, null)), PdfLanguage.EN), false), "Water");
    }

    private static PortalReview answered(String answer) {
        return new PortalReview(ReviewState.DISPUTED, DisputeReason.OTHER, "No", AT,
                List.of(new PortalAnswer("REPLY", answer, AT)));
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
