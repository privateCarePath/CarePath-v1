package com.carepath.pdf;

import java.util.function.IntPredicate;

/** Makes text that people typed safe to print, without losing anything silently. */
public final class PrintableText {

    /** The library would print "#", which doctors also write for "fracture". */
    static final String MISSING = "[?]";

    private PrintableText() {
    }

    /**
     * Drops control and direction characters (one of those can turn a line around), and puts one
     * {@link #MISSING} for each run of characters the fonts lack. Line breaks become {@code \n}.
     */
    public static String clean(String raw, IntPredicate hasGlyph) {
        if (raw == null) {
            return "";
        }
        StringBuilder text = new StringBuilder(raw.length());
        boolean inMissing = false;
        for (int codePoint : raw.replace("\r\n", "\n").replace('\r', '\n').codePoints().toArray()) {
            int shown = codePoint == '\t' || codePoint == '\u00A0' ? ' ' : codePoint;
            if (shown != '\n' && isInvisible(shown)) {
                continue;
            }
            boolean missing = shown != '\n' && (isMeaningless(shown) || !hasGlyph.test(shown));
            if (!missing) {
                text.appendCodePoint(shown);
            } else if (!inMissing) {
                text.append(MISSING);
            }
            inMissing = missing;
        }
        return text.toString();
    }

    private static boolean isInvisible(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.CONTROL || type == Character.FORMAT
                || codePoint >= 0xFE00 && codePoint <= 0xFE0F || codePoint >= 0xE0100 && codePoint <= 0xE01EF;
    }

    /** Half a character, a symbol font's private code, or one Unicode doesn't know. */
    private static boolean isMeaningless(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.SURROGATE || type == Character.PRIVATE_USE || type == Character.UNASSIGNED;
    }
}
