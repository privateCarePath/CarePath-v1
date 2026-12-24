package com.carepath.pdf;

import org.w3c.dom.Document;

/** Turns a page tree into a PDF. The library behind it can be swapped without touching what is printed. */
public interface PdfPrinter {

    /**
     * Prints an HTML tree. Nothing it refers to by address is loaded, so its style sheet must stand in the
     * tree. The font families are {@code 'Plex Arabic'} (regular and bold), {@code 'Plex'} (regular, with
     * the Greek letters the first one lacks) and {@code 'DejaVu'} (regular, with boxes, bullets and other signs).
     *
     * @param rightToLeft the direction of text that doesn't say
     * @throws PrintTooLongException when the print was stopped because it took too long
     */
    byte[] print(Document page, boolean rightToLeft);

    /** Whether the fonts can show the character, in either direction. */
    boolean hasGlyph(int codePoint);
}
