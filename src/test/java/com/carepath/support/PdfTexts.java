package com.carepath.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/** Reads a PDF back for the tests. */
public final class PdfTexts {

    private PdfTexts() {
    }

    /** The text, with joined Arabic shapes as plain letters and every run of white space as one space. */
    public static String of(byte[] pdf) {
        return read(pdf).replaceAll("\\s+", " ").strip();
    }

    /** The text of each page, as {@link #of} gives it. */
    public static List<String> ofPages(byte[] pdf) {
        List<String> pages = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                PDFTextStripper reader = new PDFTextStripper();
                reader.setSortByPosition(true);
                reader.setStartPage(page);
                reader.setEndPage(page);
                pages.add(Normalizer.normalize(reader.getText(document), Normalizer.Form.NFKC)
                        .replaceAll("\\s+", " ").strip());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return pages;
    }

    public static List<String> lines(byte[] pdf) {
        return read(pdf).lines().map(String::strip).toList();
    }

    private static String read(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper reader = new PDFTextStripper();
            // As a person reads it: the file holds a line's pieces in the order they were drawn.
            reader.setSortByPosition(true);
            return Normalizer.normalize(reader.getText(document), Normalizer.Form.NFKC);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The characters as the glyphs on the page have them, in no useful order. */
    public static String glyphs(byte[] pdf) {
        StringBuilder glyphs = new StringBuilder();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    positions.forEach(position -> glyphs.append(position.getUnicode()));
                }
            }.getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return glyphs.toString();
    }

    /** Every place where an Arabic letter touches a Latin letter or a digit on the page, with no space between. */
    public static List<String> touchingScripts(byte[] pdf) {
        List<TextPosition> glyphs = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    positions.stream().filter(position -> !position.getUnicode().isBlank()).forEach(glyphs::add);
                }
            }.getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<String> touching = new ArrayList<>();
        for (TextPosition left : glyphs) {
            for (TextPosition right : glyphs) {
                float gap = right.getX() - left.getX() - left.getWidth();
                if (Math.abs(left.getY() - right.getY()) < 1 && Math.abs(gap) < 1
                        && isArabic(left) != isArabic(right) && isWord(left) && isWord(right)) {
                    touching.add(left.getUnicode() + right.getUnicode());
                }
            }
        }
        return touching;
    }

    /** How far from the left edge of its page a Latin word starts. */
    public static float leftOf(byte[] pdf, String word) {
        return firstGlyph(pdf, word).getX();
    }

    /** How far down its page a Latin word stands. */
    public static float topOf(byte[] pdf, String word) {
        return firstGlyph(pdf, word).getY();
    }

    private static TextPosition firstGlyph(byte[] pdf, String word) {
        List<TextPosition> glyphs = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    glyphs.addAll(positions);
                }
            }.getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        StringBuilder text = new StringBuilder();
        glyphs.forEach(glyph -> text.append(glyph.getUnicode().charAt(0)));
        int at = text.indexOf(word);
        if (at < 0 || at != text.lastIndexOf(word)) {
            throw new IllegalArgumentException(word + " is not on the page exactly once");
        }
        return glyphs.get(at);
    }

    private static boolean isWord(TextPosition glyph) {
        return Character.isLetterOrDigit(glyph.getUnicode().codePointAt(0));
    }

    private static boolean isArabic(TextPosition glyph) {
        return Character.UnicodeScript.of(glyph.getUnicode().codePointAt(0)) == Character.UnicodeScript.ARABIC;
    }

    public static int pages(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
