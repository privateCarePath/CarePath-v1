package com.carepath.pdf;

import org.w3c.dom.Document;

/** Turns a page tree into a PDF. The library behind it can be swapped without touching what is printed. */
public interface PdfPrinter {

    /**
     * Prints an HTML tree. Nothing it refers to by address is loaded, so its style sheet must stand in the
     * tree. The font families are {@code 'Plex Arabic'} (regular and bold) and {@code 'Plex'} (regular, with
     * the Greek letters the first one lacks).
     *
     * @param rightToLeft the direction of text that doesn't say
     */
    byte[] print(Document page, boolean rightToLeft);

    /** Whether one of the fonts can show the character. */
    boolean hasGlyph(int codePoint);
}
