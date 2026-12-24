package com.carepath.pdf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.BreakIterator;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.ibm.icu.lang.UCharacter;
import com.openhtmltopdf.bidi.support.ICUBidiReorderer;
import com.openhtmltopdf.bidi.support.ICUBidiSplitter;
import com.openhtmltopdf.layout.UrlAwareLineBreakIterator;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.TextDirection;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.util.XRLog;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;

/**
 * Prints with openhtmltopdf and the bundled fonts only: no system font and no address is ever read. The
 * library has no time limit of its own, so the clock is read wherever it calls back: at every line it breaks
 * and at every page.
 */
@Component
public class OpenHtmlPdfPrinter implements PdfPrinter {

    private static final int REGULAR = 400;
    private static final int BOLD = 700;

    static {
        // The library's log can quote the page, which is a patient's history.
        XRLog.setLoggingEnabled(false);
    }

    private final List<Font> fonts = List.of(
            Font.load("Plex Arabic", REGULAR, "IBMPlexSansArabic-Regular.ttf"),
            Font.load("Plex Arabic", BOLD, "IBMPlexSansArabic-Bold.ttf"),
            Font.load("Plex", REGULAR, "IBMPlexSans-Regular.ttf"),
            Font.load("DejaVu", REGULAR, "DejaVuSans.ttf"));
    private final Duration limit;

    /** The browser and the web server wait for 60 seconds, ten of which can go by before the print starts. */
    public OpenHtmlPdfPrinter() {
        this(Duration.ofSeconds(40));
    }

    OpenHtmlPdfPrinter(Duration limit) {
        this.limit = limit;
    }

    @Override
    public byte[] print(Document page, boolean rightToLeft) {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.useStandard14Fonts(false);
        fonts.forEach(font -> builder.useFont(() -> new ByteArrayInputStream(font.file()), font.family(),
                font.weight(), FontStyle.NORMAL, true));
        builder.useUnicodeBidiSplitter(new ICUBidiSplitter.ICUBidiSplitterFactory());
        builder.useUnicodeBidiReorderer(new ICUBidiReorderer());
        builder.defaultTextDirection(rightToLeft ? TextDirection.RTL : TextDirection.LTR);
        for (ExternalResourceControlPriority when : ExternalResourceControlPriority.values()) {
            builder.useExternalResourceAccessControl((address, type) -> false, when);
        }
        builder.withW3cDocument(page, null);
        builder.toStream(pdf);
        Deadline deadline = new Deadline(System.nanoTime() + limit.toNanos());
        builder.useUnicodeLineBreaker(new TimedLineBreaker(deadline));
        builder.usePageSupplier((document, width, height, number, shadow) -> {
            deadline.check();
            PDPage sheet = new PDPage(new PDRectangle(width, height));
            document.addPage(sheet);
            return sheet;
        });
        try {
            builder.run();
        } catch (IOException e) {
            throw new UncheckedIOException("The PDF could not be printed", e);
        }
        return pdf.toByteArray();
    }

    /** In Arabic text the library prints a sign's mirror image, so the fonts must have that as well. */
    @Override
    public boolean hasGlyph(int codePoint) {
        return inAFont(codePoint) && inAFont(UCharacter.getMirror(codePoint));
    }

    private boolean inAFont(int codePoint) {
        return fonts.stream().filter(font -> font.weight() == REGULAR)
                .anyMatch(font -> font.glyphs().getGlyphId(codePoint) != 0);
    }

    private record Deadline(long nanoTime) {

        void check() {
            if (System.nanoTime() - nanoTime >= 0) {
                throw new PrintTooLongException();
            }
        }
    }

    /** The library's own line breaker, with the clock. */
    private static final class TimedLineBreaker extends UrlAwareLineBreakIterator {
        private final Deadline deadline;

        private TimedLineBreaker(Deadline deadline) {
            super(BreakIterator.getLineInstance(Locale.US));
            this.deadline = deadline;
        }

        @Override
        public void setText(String text) {
            deadline.check();
            super.setText(text);
        }
    }

    private record Font(String family, int weight, byte[] file, CmapLookup glyphs) {

        static Font load(String family, int weight, String name) {
            try (InputStream in = OpenHtmlPdfPrinter.class.getResourceAsStream("/pdf/fonts/" + name)) {
                byte[] file = in.readAllBytes();
                try (TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(file))) {
                    return new Font(family, weight, file, font.getUnicodeCmapLookup());
                }
            } catch (IOException e) {
                throw new UncheckedIOException("The font " + name + " could not be read", e);
            }
        }
    }
}
