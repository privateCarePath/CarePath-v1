package com.carepath.mail;

import org.springframework.web.util.HtmlUtils;

/**
 * The words of the staff emails (SER-9): the clinic's name, and a code or a link. No patient data, and
 * nobody's name or role. Each carries both languages, Arabic first, because the server doesn't know which
 * one a person reads.
 */
public final class StaffMails {

    private static final String IGNORE_AR = "لو ماطلبتش ده، تجاهله. ومتبعتوش لحد.";
    private static final String IGNORE_EN = "If you didn't ask for this, ignore it. Don't share it with anyone.";

    private StaffMails() {
    }

    /** The code that confirms an email (SER-2). */
    public static Mail code(String clinicName, String code) {
        String strong = "<p style=\"font-size:24px\"><bdi dir=\"ltr\"><strong>" + code + "</strong></bdi></p>";
        return mail("كود CarePath بتاعك | Your CarePath code",
                "الكود ده بيأكّد إيميلك في " + clinicName + ". شغال لمدة 15 دقيقة.",
                "This code confirms your email at " + clinicName + ". It works for 15 minutes.",
                code, strong, strong);
    }

    /** The link to choose a new password (SER-5). */
    public static Mail resetLink(String clinicName, String url) {
        String open = "<p><a href=\"" + HtmlUtils.htmlEscape(url) + "\">";
        return mail("اختار كلمة مرور جديدة لـ CarePath | Choose a new CarePath password",
                "الرابط ده بيختار كلمة مرور جديدة لحسابك في " + clinicName + ". شغال مرة واحدة، لمدة ساعة.",
                "This link chooses a new password for your account at " + clinicName + ". It works once, for one hour.",
                url, open + "اختار كلمة مرور جديدة</a></p>", open + "Choose a new password</a></p>");
    }

    private static Mail mail(String subject, String ar, String en, String value, String htmlAr, String htmlEn) {
        String text = ar + "\n\n" + value + "\n\n" + IGNORE_AR + "\n\n---\n\n" + en + "\n\n" + value + "\n\n" + IGNORE_EN
                + "\n";
        String html = "<div dir=\"rtl\" lang=\"ar\">" + p(ar) + htmlAr + p(IGNORE_AR) + "</div><hr>"
                + "<div dir=\"ltr\" lang=\"en\">" + p(en) + htmlEn + p(IGNORE_EN) + "</div>";
        return new Mail(subject, text, html);
    }

    private static String p(String text) {
        return "<p>" + HtmlUtils.htmlEscape(text, "UTF-8") + "</p>";
    }
}
