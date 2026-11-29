package com.carepath.logging;

import java.util.regex.Pattern;

/**
 * Masks personal and clinical data out of anything on its way to the application
 * log. This is the single implementation behind every masking hook; today that is
 * {@link com.carepath.web.LogSanitizer}, and the Logback converters port with the
 * logging phase.
 *
 * <p>The application's own code never logs a national ID, name, diagnosis, e-mail
 * or phone, and never logs request or response bodies; that discipline is the
 * primary control. This masker is the backstop for driver and framework
 * messages (a Postgres unique-violation detail quotes the offending value), for
 * stack traces, and for future careless log statements.
 *
 * <p>In order, each pass feeding the next: labelled values ({@code national_id=...},
 * {@code "diagnosis":"..."}), e-mail addresses, and runs of seven or more digits
 * (national IDs are 14 digits). Deliberately conservative: masking something
 * harmless costs nothing, leaking a national ID is a reportable incident.
 */
public final class PhiMasker {

    /** The placeholder written in place of every masked value. */
    public static final String REDACTED = "[REDACTED]";

    private static final Pattern LABELLED_VALUE = Pattern.compile(
            "(?i)([\"']?\\b(?:national_?id|full_?name|patient_?name|first_?name|last_?name|diagnosis|notes"
                    + "|password|password_?hash|phone|mobile|email|address|identifier_?value"
                    + "|revocation_?reason|otp_?code)\\b[\"']?\\s*[:=]\\s*)"
                    + "(\"[^\"]*\"|'[^']*'|[^,;&}\\])\\s]+)");

    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\d{7,}");

    private PhiMasker() {
    }

    /**
     * @return {@code value} with every recognised personal/clinical value replaced by
     *         {@link #REDACTED}; {@code null} in, {@code null} out.
     */
    public static String mask(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        String masked = LABELLED_VALUE.matcher(value).replaceAll("$1" + REDACTED);
        masked = EMAIL.matcher(masked).replaceAll(REDACTED);
        return LONG_DIGIT_RUN.matcher(masked).replaceAll(REDACTED);
    }
}
