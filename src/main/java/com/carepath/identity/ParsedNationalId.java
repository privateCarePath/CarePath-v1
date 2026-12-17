package com.carepath.identity;

import java.time.LocalDate;

/**
 * A national ID that passed {@link NationalIdParser}: its 14 ASCII digits and what
 * they say about the holder. Lives only in memory for one request; the digits go
 * to the hasher and nowhere else (D17).
 *
 * @param digits      the 14 digits, ASCII, no spaces
 * @param dateOfBirth from digits 1 to 7
 * @param gender      {@code "M"} or {@code "F"}, from digit 13
 */
public record ParsedNationalId(String digits, LocalDate dateOfBirth, String gender) {

    /** Never the digits: a parsed ID reaches logs only by accident. */
    /** The two-digit birth-governorate code (digits 8–9); not secret on its own. */
    public String governorateCode() {
        return digits.substring(7, 9);
    }

    @Override
    public String toString() {
        return "ParsedNationalId[redacted]";
    }
}
