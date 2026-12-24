package com.carepath.portal;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import com.carepath.review.DisputeReason;

/** The PDF's own words in one language. Dates are Cairo time with Western digits, as on the portal. */
record HistoryLabels(String copy, String born, String notes, String corrected, String correctionReason,
                     String reported, String answered, String nothing, String notCovered, String marks,
                     String page, String pageOf,
                     Map<DisputeReason, String> reasons, DateTimeFormatter day, DateTimeFormatter time,
                     PdfLanguage language) {

    private static final Locale EGYPT = Locale.forLanguageTag("ar-EG");

    private static final HistoryLabels ARABIC = new HistoryLabels("نسخة المريض", "مواليد", "ملاحظات", "تصحيح",
            "سبب التصحيح", "المريض بلغ عن مشكلة في الزيارة دي", "العيادة ردت", "لسه مفيش زيارات تتعرض.",
            "الملف ده فيه الزيارات بس. الحساسية والأدوية ونتايج التحاليل مش مكتوبة هنا.",
            "مكان حرف أو رمز مقدرناش نطبعه.", "صفحة", "من",
            Map.of(DisputeReason.I_DID_NOT_ATTEND, "مكنتش في العيادة اليوم ده",
                    DisputeReason.ATTENDED_BUT_CONTENT_WRONG, "كنت هناك، بس المكتوب غلط",
                    DisputeReason.NOT_THIS_DOCTOR, "اللي كشف عليّا دكتور تاني",
                    DisputeReason.OTHER, "حاجة تانية"),
            DateTimeFormatter.ofPattern("d MMMM uuuu", EGYPT), DateTimeFormatter.ofPattern("d MMMM uuuu، HH:mm", EGYPT),
            PdfLanguage.AR);

    private static final HistoryLabels ENGLISH = new HistoryLabels("Patient's copy", "born", "Notes", "Corrected",
            "Reason for the correction", "The patient reported a problem with this visit", "The clinic answered",
            "No visits to show yet.",
            "Visits only. Allergies, medicines and test results are not listed here.",
            "stands for a character that couldn't be printed.", "Page", "of",
            Map.of(DisputeReason.I_DID_NOT_ATTEND, "I wasn't at the clinic that day",
                    DisputeReason.ATTENDED_BUT_CONTENT_WRONG, "I was there, but what's written is wrong",
                    DisputeReason.NOT_THIS_DOCTOR, "I saw a different doctor",
                    DisputeReason.OTHER, "Something else"),
            DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.UK),
            DateTimeFormatter.ofPattern("d MMMM uuuu, HH:mm", Locale.UK), PdfLanguage.EN);

    static HistoryLabels of(PdfLanguage language) {
        return language == PdfLanguage.AR ? ARABIC : ENGLISH;
    }

    String reason(DisputeReason reason) {
        return reasons.get(reason);
    }

    /** Arabic counts change the noun's form, so there the number stands after it. */
    String counts(int visits, int clinics) {
        return language == PdfLanguage.AR
                ? "عدد الزيارات: " + visits + " · عدد العيادات: " + clinics
                : visits + (visits == 1 ? " visit · " : " visits · ") + clinics + (clinics == 1 ? " clinic" : " clinics");
    }

    String comma() {
        return language == PdfLanguage.AR ? "،" : ",";
    }

    String date(LocalDate date) {
        return day.format(date);
    }

    String dateTime(OffsetDateTime at) {
        return time.format(at.atZoneSameInstant(PortalHistoryService.CAIRO));
    }
}
