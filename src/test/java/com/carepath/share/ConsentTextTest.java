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
                "أوافق على فتح زياراتي والحساسية المسجّلة ليا في العيادات اللي اخترتها فوق لـمنى عادل في عيادة النيل، لحد "
                        + "31 ديسمبر 2026، 20:15. القراية بس، من غير تعديل. وأقدر أوقف ده في أي وقت من صفحة "
                        + "«مين يقدر يشوف ملفي».");
    }

    @Test
    void english() {
        assertThat(ConsentText.text(ShareLanguage.EN, "Mona Adel", "Nile Clinic", UNTIL)).isEqualTo(
                "I agree that Mona Adel at Nile Clinic may read my visits and my allergies from the clinics I chose above, "
                        + "until 31 December 2026, 20:15. Reading only, without changing anything. I can stop this at any "
                        + "time from \"Who can see my record\".");
    }

    @Test
    void aNameIsNeverReadAsPartOfTheText() {
        assertThat(ConsentText.text(ShareLanguage.EN, "{clinic} $1 \\", "{time}", UNTIL))
                .startsWith("I agree that {clinic} $1 \\ at {time} may read");
    }

    @Test
    void theTextIsStillADraft() {
        assertThat(ConsentText.VERSION).isEqualTo("draft-1");
        assertThat(ConsentText.isDraft()).isTrue();
    }
}
