package com.carepath.pdf;

import java.util.function.IntPredicate;

/** Makes text that people typed safe to print, without losing anything silently. */
public final class PrintableText {

    /** The library would print "#", which doctors also write for "fracture". */
    public static final String MISSING = "[?]";

    /** Signs the fonts lack, with one they have that means the same. The last three are Word's own bullets. */
    private static final String BULLETS = "\u25CF\u25AA\u25A0\u25E6\u2023\u2043\u25BA\u25B6\u25C6\u25FE"
            + "\u27A2\u27A4\uF0B7\uF0A7\uF0D8";
    private static final String ARROWS = "\u21D2\u2794\u279C\u279D\u279E\u2B95";

    private PrintableText() {
    }

    /**
     * Drops control and direction characters (one of those can turn a line around), and puts one
     * {@link #MISSING} for each run of characters the fonts lack. Every kind of line break becomes
     * {@code \n} and every kind of space a plain one, so words and numbers stay apart.
     */
    public static String clean(String raw, IntPredicate hasGlyph) {
        if (raw == null) {
            return "";
        }
        StringBuilder text = new StringBuilder(raw.length());
        boolean inMissing = false;
        for (int codePoint : raw.replace("\r\n", "\n").codePoints().toArray()) {
            int shown = shown(codePoint, hasGlyph);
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

    public static boolean isLineBreak(int codePoint) {
        return switch (codePoint) {
            case '\n', '\r', 0x0B, '\f', 0x85, 0x2028, 0x2029 -> true;
            default -> false;
        };
    }

    private static int shown(int codePoint, IntPredicate hasGlyph) {
        if (isLineBreak(codePoint)) {
            return '\n';
        }
        if (codePoint == '\t' || Character.getType(codePoint) == Character.SPACE_SEPARATOR) {
            return ' ';
        }
        if (hasGlyph.test(codePoint) && !isMeaningless(codePoint)) {
            return codePoint;
        }
        if (BULLETS.indexOf(codePoint) >= 0) {
            return '\u2022';
        }
        if (ARROWS.indexOf(codePoint) >= 0) {
            return '\u2192';
        }
        return codePoint == 0x2714 ? '\u2713' : codePoint;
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
