package com.carepath.share;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

/** The words a patient agrees to, as the spec has them. */
class ConsentTextTest {

    /** 8:15 in the evening in Cairo, in winter. */
    private static final OffsetDateTime UNTIL = OffsetDateTime.parse("2026-12-31T18:15:00Z");

    @Test
    void arabic() {
        assertThat(ConsentText.text(ShareLanguage.AR, "منى عادل", "عيادة النيل", UNTIL)).isEqualTo(
                "أوافق إن منى عادل في عيادة النيل يقرا اللي مكتوب عني في العيادات اللي اخترتها فوق: زياراتي بملاحظات الدكاترة، "
                        + "وأي بلاغ مني عنها ورد العيادة عليه، والحساسية المسجّلة ليا. ده لحد 31 ديسمبر 2026، 20:15. القراية بس، "
                        + "من غير تعديل. وأقدر أوقف ده في أي وقت من صفحة «مين يقدر يشوف ملفي».");
    }

    @Test
    void english() {
        assertThat(ConsentText.text(ShareLanguage.EN, "Mona Adel", "Nile Clinic", UNTIL)).isEqualTo(
                "I agree that Mona Adel at Nile Clinic may read what the clinics I chose above wrote about me: my visits "
                        + "with the doctors' notes, anything I reported about a visit and the clinic's answer, and my allergies. "
                        + "This is until 31 December 2026, 20:15. Reading only, without changing anything. I can stop this at "
                        + "any time from \"Who can see my record\".");
    }

    @Test
    void aNameIsNeverReadAsPartOfTheText() {
        assertThat(ConsentText.text(ShareLanguage.EN, "{clinic} $1 \\", "{time}", UNTIL))
                .startsWith("I agree that {clinic} $1 \\ at {time} may read");
    }

    @Test
    void theTextIsStillADraft() {
        assertThat(ConsentText.VERSION).isEqualTo("draft-2");
        assertThat(ConsentText.isDraft()).isTrue();
    }
}
