package com.carepath.share;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the patient agrees to (SHR-5). Each share keeps the version, so the files of a version are never edited once
 * somebody agreed to them: a new wording is a new version, with its own files.
 */
public final class ConsentText {

    /** Temporary, until the lawyer has written the text. A draft's name starts with "draft". */
    public static final String VERSION = "draft-2";

    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    private static final Pattern BLANK = Pattern.compile("\\{(doctor|clinic|time)}");

    private static final Map<ShareLanguage, String> TEXTS = new EnumMap<>(Map.of(
            ShareLanguage.AR, read("ar"), ShareLanguage.EN, read("en")));
    private static final Map<ShareLanguage, DateTimeFormatter> TIMES = new EnumMap<>(Map.of(
            ShareLanguage.AR, DateTimeFormatter.ofPattern("d MMMM uuuu، HH:mm", Locale.forLanguageTag("ar-EG")),
            ShareLanguage.EN, DateTimeFormatter.ofPattern("d MMMM uuuu, HH:mm", Locale.UK)));

    private ConsentText() {
    }

    static boolean isDraft() {
        return VERSION.startsWith("draft");
    }

    /** In one pass, so that a name with braces in it stays a name. */
    static String text(ShareLanguage language, String doctor, String clinic, OffsetDateTime until) {
        Map<String, String> values = Map.of("doctor", doctor, "clinic", clinic,
                "time", TIMES.get(language).format(until.atZoneSameInstant(CAIRO)));
        return BLANK.matcher(TEXTS.get(language))
                .replaceAll(blank -> Matcher.quoteReplacement(values.get(blank.group(1))));
    }

    private static String read(String language) {
        try (InputStream in = ConsentText.class.getResourceAsStream(
                "/consent/record-share/" + VERSION + "." + language + ".txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
