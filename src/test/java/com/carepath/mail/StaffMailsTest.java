package com.carepath.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** What the two staff emails say (SER-9): both languages, a clinic's name, and a code or a link. */
class StaffMailsTest {

    private static final String LINK = "https://app.example.com/reset-password#token=abc_DEF-123";

    @Test
    void theCode_isThereOncePerLanguage_arabicFirst() {
        Mail mail = StaffMails.code("Nile Clinic", "045612");

        assertThat(mail.subject()).isEqualTo("كود CarePath بتاعك | Your CarePath code");
        for (String body : List.of(mail.text(), mail.html())) {
            assertThat(body.split("045612", -1)).hasSize(3);
            assertThat(body).contains("Nile Clinic");
            assertThat(body.indexOf("تجاهله")).isPositive().isLessThan(body.indexOf("ignore it"));
        }
        assertThat(mail.html()).contains("<div dir=\"rtl\" lang=\"ar\">", "<div dir=\"ltr\" lang=\"en\">");
    }

    @Test
    void theLink_isThereOncePerLanguage() {
        Mail mail = StaffMails.resetLink("عيادة النيل", LINK);

        assertThat(mail.subject()).isEqualTo("اختار كلمة مرور جديدة لـ CarePath | Choose a new CarePath password");
        assertThat(mail.text().split(LINK, -1)).hasSize(3);
        assertThat(mail.html().split("href=\"" + LINK + "\"", -1)).hasSize(3);
        assertThat(mail.text()).contains("عيادة النيل", "one hour", "ساعة");
    }

    @Test
    void aClinicsName_cannotAddMarkup_andStaysOutOfTheSubject() {
        for (Mail mail : List.of(StaffMails.code("<b>A&B</b>", "123456"), StaffMails.resetLink("<b>A&B</b>", LINK))) {
            assertThat(mail.html()).contains("&lt;b&gt;A&amp;B&lt;/b&gt;").doesNotContain("<b>A");
            assertThat(mail.text()).contains("<b>A&B</b>");
            assertThat(mail.subject()).doesNotContain("A&B");
        }
    }

    @Test
    void toString_showsNothing() {
        assertThat(StaffMails.code("Nile", "123456")).hasToString("Mail[REDACTED]");
    }
}
