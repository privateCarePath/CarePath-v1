package com.carepath.portal;

import java.time.LocalDate;
import java.util.List;

import com.carepath.pdf.PrintableText;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;

/**
 * Everything the patient's PDF shows. The visits are newest first, with their notes, and none of them is
 * withdrawn. The name and the birth date are null when the clinic's file has none.
 */
public record PortalHistory(String patientName, LocalDate birthDate, int clinics, List<PortalVisitResponse> visits) {

    private static final long MAX_CHARACTERS = 1_000_000;
    /**
     * With a million characters: at most about 2,400 pages and 200 MB of memory. Ordinary notes take ten
     * seconds; letters in turn from both scripts, without a space, can take minutes.
     */
    private static final long MAX_PIECES = 100_000;
    private static final int LINE = 2;
    /** The date, the names and the labels around what was written. */
    private static final int ENTRY = 6;

    /**
     * False for a history the server might not have the memory to print. It would stop, for every clinic.
     * Pages count as well as characters: a line break takes a whole line.
     */
    boolean fitsInOneFile() {
        Size size = new Size();
        for (PortalVisitResponse visit : visits) {
            size.addEntry(visit.review(), visit.diagnosis(), visit.notes(), visit.correctionReason());
            for (PortalCorrection correction : visit.corrections()) {
                size.addEntry(correction.review(), correction.diagnosis(), correction.notes(), correction.reason());
            }
        }
        return size.characters <= MAX_CHARACTERS && size.pieces <= MAX_PIECES;
    }

    /** What decides the time and memory a history takes to print. */
    private static final class Size {
        private long characters;
        /** What is laid out on its own: lines, and stretches of Arabic or Latin inside them. */
        private long pieces;

        private void addEntry(PortalReview review, String... texts) {
            pieces += ENTRY;
            for (String text : texts) {
                add(text);
            }
            if (review != null) {
                pieces += ENTRY;
                add(review.detail());
                for (PortalAnswer answer : review.answers()) {
                    pieces += ENTRY;
                    add(answer.body());
                }
            }
        }

        private void add(String text) {
            if (text == null) {
                return;
            }
            characters += text.length();
            Boolean arabic = null;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (PrintableText.isLineBreak(c)) {
                    pieces += LINE;
                    continue;
                }
                Boolean now = isArabic(c);
                if (now != null) {
                    if (arabic != null && !now.equals(arabic)) {
                        pieces++;
                    }
                    arabic = now;
                }
            }
        }

        /** Null for spaces and signs, which go with the text around them. */
        private static Boolean isArabic(char c) {
            return switch (Character.getDirectionality(c)) {
                case Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true;
                case Character.DIRECTIONALITY_LEFT_TO_RIGHT, Character.DIRECTIONALITY_EUROPEAN_NUMBER,
                        Character.DIRECTIONALITY_ARABIC_NUMBER -> false;
                default -> null;
            };
        }
    }

    @Override
    public String toString() {
        return "PortalHistory[visits=" + visits.size() + "]";
    }
}
