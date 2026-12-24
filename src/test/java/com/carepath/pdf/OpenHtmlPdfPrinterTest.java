package com.carepath.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.xml.parsers.DocumentBuilderFactory;

import com.carepath.support.PdfTexts;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

class OpenHtmlPdfPrinterTest {

    private static final OpenHtmlPdfPrinter PRINTER = new OpenHtmlPdfPrinter();

    @Test
    void arabicLettersAreJoined() {
        byte[] pdf = print("ارتجاج", true);

        assertThat(PdfTexts.glyphs(pdf)).matches("(?s).*[\\uFE70-\\uFEFC].*");
        assertThat(PdfTexts.of(pdf)).contains("ارتجاج");
    }

    @Test
    void mixedLines_keepNumbersAndLatin() {
        assertThat(PdfTexts.of(print("الأدوية: Paracetamol 500mg (3 مرات)", true)))
                .contains("Paracetamol 500mg").contains("3").contains("مرات").contains("الأدوية");
    }

    @Test
    void greekAndSymbols_arePrinted_inRegularAndBold() {
        String text = "β-blocker μg ↑ ≥ °";
        String normalised = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);

        assertThat(PdfTexts.of(print(text, false))).contains(normalised);
        assertThat(PdfTexts.of(PRINTER.print(page("h1", text), false))).contains(normalised);
        assertThat(text.codePoints()).allMatch(PRINTER::hasGlyph);
        assertThat(PRINTER.hasGlyph("👍".codePointAt(0))).isFalse();
    }

    /** A doctor must be able to tell a ticked box from an empty one, and up from down. */
    @Test
    void signsInClinicNotes_printAsWritten() {
        String signs = "☐ ☑ ☒ □ ■ ▪ ▫ ● ○ ◦ ◆ ❖ ► ➢ ▲ ▼ ✓ ✔ ✗ ✘ ⇑ ⇓ ⇐ ⇒ ➔ ⁺ ⁻ ℃ ♀ ♂ ⚠ ① ∅";

        assertThat(signs.codePoints()).allMatch(PRINTER::hasGlyph);
        for (boolean rightToLeft : new boolean[] {false, true}) {
            String printed = PdfTexts.glyphs(print(signs, rightToLeft));
            assertThat(signs.replace(" ", "").codePoints().filter(sign -> printed.indexOf(sign) < 0)
                    .mapToObj(Character::toString)).isEmpty();
        }
    }

    /**
     * The library prints "#" for what it can't, and a doctor reads that as "fracture". In Arabic text it turns
     * signs such as brackets around, and a font can have a sign without its mirror image.
     */
    @Test
    void nothingPrintsAsAFracture() {
        String everything = IntStream.rangeClosed(' ', 0x1FFFF).filter(sign -> sign != '#')
                .mapToObj(Character::toString)
                .filter(sign -> PrintableText.clean(sign, PRINTER::hasGlyph).equals(sign))
                .collect(Collectors.joining(" ا "));

        assertThat(everything.length()).isGreaterThan(10_000);
        for (boolean rightToLeft : new boolean[] {false, true}) {
            assertThat(PdfTexts.glyphs(print(everything, rightToLeft))).doesNotContain("#");
        }
        assertThat(PRINTER.hasGlyph('(')).isTrue();
        assertThat(PrintableText.clean("5\u221510", PRINTER::hasGlyph)).isEqualTo("5/10");
    }

    /** Without the limit this one takes about fifteen seconds, and nine of them take minutes. */
    @Test
    void aPrintThatTakesTooLong_isStopped() {
        OpenHtmlPdfPrinter hurried = new OpenHtmlPdfPrinter(Duration.ofMillis(500));

        assertTimeout(Duration.ofSeconds(6), () -> assertThatThrownBy(
                () -> hurried.print(page("p", "اa".repeat(5_000)), true)).isInstanceOf(PrintTooLongException.class));
        assertThatThrownBy(() -> new OpenHtmlPdfPrinter(Duration.ZERO).print(page("p", "Rest"), false))
                .isInstanceOf(PrintTooLongException.class);
    }

    @Test
    void onlyBundledFonts_areEmbedded() throws Exception {
        List<String> fonts = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(print("Rest راحة β ☑", false))) {
            for (PDPage page : pdf.getPages()) {
                for (COSName name : page.getResources().getFontNames()) {
                    var font = page.getResources().getFont(name);
                    assertThat(font.isEmbedded()).as(font.getName()).isTrue();
                    fonts.add(font.getName());
                }
            }
        }
        assertThat(fonts).isNotEmpty().allMatch(name -> name.matches(".*(IBMPlexSans|DejaVuSans).*"));
    }

    @Test
    void nothingIsFetched() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(500);
            Document page = page("p", "text");
            for (String src : List.of("http://127.0.0.1:" + server.getLocalPort() + "/x.png",
                    "file:///etc/hostname")) {
                Element image = page.createElement("img");
                image.setAttribute("src", src);
                page.getDocumentElement().getLastChild().appendChild(image);
            }

            byte[] pdf = PRINTER.print(page, false);

            assertThatThrownBy(server::accept).isInstanceOf(SocketTimeoutException.class);
            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(document.getPage(0).getResources().getXObjectNames()).isEmpty();
            }
        }
    }

    @Test
    void aNoteWithoutSpaces_wraps() {
        byte[] pdf = assertTimeout(Duration.ofSeconds(10), () -> print("W".repeat(10_000), false));

        assertThat(PdfTexts.pages(pdf)).isGreaterThan(1);
        assertThat(PdfTexts.of(pdf).replace(" ", "")).isEqualTo("W".repeat(10_000));
    }

    @Test
    void twoAtOnce_giveTheSameText() {
        String arabic = PdfTexts.of(print("راحة أسبوع", true));
        String english = PdfTexts.of(print("One week of rest", false));

        for (int i = 0; i < 5; i++) {
            var first = CompletableFuture.supplyAsync(() -> print("راحة أسبوع", true));
            var second = CompletableFuture.supplyAsync(() -> print("One week of rest", false));
            assertThat(PdfTexts.of(first.join())).isEqualTo(arabic);
            assertThat(PdfTexts.of(second.join())).isEqualTo(english);
        }
    }

    private static byte[] print(String text, boolean rightToLeft) {
        return PRINTER.print(page("p", text), rightToLeft);
    }

    private static Document page(String tag, String text) {
        try {
            Document page = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
            Element html = page.createElement("html");
            page.appendChild(html);
            Element head = page.createElement("head");
            html.appendChild(head);
            Element style = page.createElement("style");
            style.setTextContent("body { font-family: 'Plex Arabic', 'Plex', 'DejaVu' } p { word-wrap: break-word }");
            head.appendChild(style);
            Element body = page.createElement("body");
            html.appendChild(body);
            Element element = page.createElement(tag);
            element.setTextContent(text);
            body.appendChild(element);
            return page;
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }
}
