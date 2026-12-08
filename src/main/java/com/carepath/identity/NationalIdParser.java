package com.carepath.identity;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Set;

import com.carepath.service.DomainError;
import com.carepath.service.DomainException;

/**
 * Reads an Egyptian national ID as typed from a physical card (D17).
 *
 * <p>Layout, 14 digits: century (2 = 1900s, 3 = 2000s), birth date YYMMDD,
 * governorate (two digits), three sequence digits, a gender digit (odd = male),
 * and a check digit. The check digit is not checked yet: its algorithm is not
 * published, and a wrong guess would refuse real cards.
 *
 * <p>Arabic-Indic digits and spaces are accepted, since that is how the number is
 * printed and how people group it. Anything else is refused with
 * {@link DomainError#NATIONAL_ID_INVALID}, whose message is fixed: the input never
 * reaches an exception, a log line or a response.
 */
public final class NationalIdParser {

    /** The governorate codes in use, including 88 for people born abroad. */
    private static final Set<String> GOVERNORATES = Set.of(
            "01", "02", "03", "04",
            "11", "12", "13", "14", "15", "16", "17", "18", "19",
            "21", "22", "23", "24", "25", "26", "27", "28", "29",
            "31", "32", "33", "34", "35",
            "88");

    private NationalIdParser() {
    }

    /**
     * @param raw   the number as typed; may hold Arabic-Indic digits and spaces
     * @param today the date a birth date may not be after
     * @throws DomainException with {@link DomainError#NATIONAL_ID_INVALID} for anything else
     */
    public static ParsedNationalId parse(String raw, LocalDate today) {
        if (raw == null) {
            throw invalid();
        }
        String digits = normalize(raw);
        if (!digits.matches("[23][0-9]{13}")) {
            throw invalid();
        }

        int century = digits.charAt(0) == '2' ? 1900 : 2000;
        LocalDate dateOfBirth;
        try {
            dateOfBirth = LocalDate.of(
                    century + Integer.parseInt(digits.substring(1, 3)),
                    Integer.parseInt(digits.substring(3, 5)),
                    Integer.parseInt(digits.substring(5, 7)));
        } catch (DateTimeException e) {
            throw invalid();
        }
        if (dateOfBirth.isAfter(today)) {
            throw invalid();
        }
        if (!GOVERNORATES.contains(digits.substring(7, 9))) {
            throw invalid();
        }
        String gender = (digits.charAt(12) - '0') % 2 == 1 ? "M" : "F";
        return new ParsedNationalId(digits, dateOfBirth, gender);
    }

    /** Arabic-Indic and Extended Arabic-Indic digits to ASCII; every kind of space removed. */
    private static String normalize(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '٠' && c <= '٩') {
                out.append((char) ('0' + (c - '٠')));
            } else if (c >= '۰' && c <= '۹') {
                out.append((char) ('0' + (c - '۰')));
            } else if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static DomainException invalid() {
        return new DomainException(DomainError.NATIONAL_ID_INVALID);
    }
}
