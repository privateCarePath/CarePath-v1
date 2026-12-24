package com.carepath.pdf;

import java.util.function.IntPredicate;

/** Makes text that people typed safe to print, without losing anything silently. */
public final class PrintableText {

    /** The library would print "#", which doctors also write for "fracture". */
    public static final String MISSING = "[?]";

    /**
     * Signs the fonts lack, each followed by one they have that means the same: Word's own bullets, boxes,
     * ticks and arrow, which only its symbol fonts understand, the division slash, and the coloured signs of
     * phones.
     */
    private static final String STAND_INS = "\uF0B7\u2022" + "\uF0A7\u2022" + "\uF0D8\u2022"
            + "\uF0A8\u2610" + "\uF06F\u2610" + "\uF0FE\u2611" + "\uF0FD\u2612"
            + "\uF0FC\u2714" + "\uF0FB\u2718" + "\uF0E0\u2192"
            + "\u2215/" + "\u2B1C\u2610" + "\u2B1B\u25A0" + "\u2705\u2714" + "\u274E\u2612";

    /**
     * The library measures text without a space again for every line, once per stretch of one direction, so
     * a long one takes minutes. No ordinary text comes near this number of stretches without a space.
     */
    private static final int MAX_STRETCHES = 100;

    /** The key that phones draw around a number, after the number itself. */
    private static final int KEYCAP = 0x20E3;

    private PrintableText() {
    }

    /**
     * Drops control and direction characters (one of those can turn a line around), and puts one
     * {@link #MISSING} for each run of characters the fonts lack. Every kind of line break becomes
     * {@code \n} and every kind of space a plain one, so words and numbers stay apart. Endless text that
     * keeps changing direction gets a line break after every {@value #MAX_STRETCHES} stretches.
     */
    public static String clean(String raw, IntPredicate hasGlyph) {
        if (raw == null) {
            return "";
        }
        StringBuilder text = new StringBuilder(raw.length());
        boolean inMissing = false;
        Boolean direction = null;
        int stretches = 0;
        for (int codePoint : raw.replace("\r\n", "\n").codePoints().toArray()) {
            int shown = shown(codePoint, hasGlyph);
            if (shown != '\n' && isInvisible(shown)) {
                continue;
            }
            Boolean now = isRightToLeft(shown);
            if (Character.isWhitespace(shown)) {
                stretches = 0;
            } else if (now != null) {
                if (!now.equals(direction) && ++stretches > MAX_STRETCHES) {
                    text.append('\n');
                    stretches = 1;
                }
                direction = now;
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

    /** Null for spaces and signs, which go with the text around them. Digits read left to right. */
    public static Boolean isRightToLeft(int codePoint) {
        return switch (Character.getDirectionality(codePoint)) {
            case Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true;
            case Character.DIRECTIONALITY_LEFT_TO_RIGHT, Character.DIRECTIONALITY_EUROPEAN_NUMBER,
                    Character.DIRECTIONALITY_ARABIC_NUMBER -> false;
            default -> null;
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
        for (int i = 0; i < STAND_INS.length(); i += 2) {
            if (STAND_INS.charAt(i) == codePoint) {
                return STAND_INS.charAt(i + 1);
            }
        }
        return codePoint;
    }

    private static boolean isInvisible(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.CONTROL || type == Character.FORMAT || codePoint == KEYCAP
                || codePoint >= 0xFE00 && codePoint <= 0xFE0F || codePoint >= 0xE0100 && codePoint <= 0xE01EF;
    }

    /** Half a character, a symbol font's private code, or one Unicode doesn't know. */
    private static boolean isMeaningless(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.SURROGATE || type == Character.PRIVATE_USE || type == Character.UNASSIGNED;
    }
}
