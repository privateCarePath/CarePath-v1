package com.carepath.patient;

import java.util.Locale;

/**
 * Cleans what a desk types before any check (ID-R10): Arabic-Indic and Persian
 * digits become ASCII, and the spaces and dashes people put inside numbers go.
 * Pure functions, shared by the request records and the search parser.
 */
public final class PatientInput {

    private PatientInput() {
    }

    /** ASCII digits for Arabic-Indic and Persian ones; every other character unchanged. */
    public static String westernDigits(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '٠' && c <= '٩') {
                out.append((char) ('0' + (c - '٠')));
            } else if (c >= '۰' && c <= '۹') {
                out.append((char) ('0' + (c - '۰')));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** A number as typed, without spaces or dashes, in ASCII digits; null when nothing is left. */
    public static String number(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = westernDigits(value).replaceAll("[\\s\\u00A0\\u200F\\u200E\\-]", "");
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** A passport number: ASCII digits, no spaces, upper case; dashes kept so they fail the format check. */
    public static String passport(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = westernDigits(value).replaceAll("[\\s\\u00A0]", "").toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** Ten or more digits, in any script: an ID or phone number, which belongs in its own field. */
    public static boolean holdsLongNumber(String value) {
        return value.codePoints().filter(Character::isDigit).count() >= 10;
    }

    /** Trimmed, inner runs of whitespace collapsed to one space; null when blank. */
    public static String text(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.strip().replaceAll("\\s+", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** The last four digits of a mobile, the only part a list ever shows. */
    public static String lastFour(String phone) {
        return phone == null || phone.length() < 4 ? null : phone.substring(phone.length() - 4);
    }

    /** Like {@link #text} but a blank stays {@code ""}: on an edit, blank means "clear it". */
    public static String textOrBlank(String value) {
        return value == null ? null : value.strip().replaceAll("\\s+", " ");
    }

    /** Like {@link #number} but a blank stays {@code ""}: on an edit, blank means "clear it". */
    public static String numberOrBlank(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = number(value);
        return cleaned == null ? "" : cleaned;
    }
}
