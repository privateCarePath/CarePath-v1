package com.carepath.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PrintableTextTest {

    @Test
    void controlAndDirectionCharacters_areDropped() {
        assertThat(clean("a\u0000b\u202Ec\u200Fd")).isEqualTo("abcd");
    }

    @Test
    void lineBreaksStay_andTabsBecomeSpaces() {
        assertThat(clean("a\r\nb\tc\u00A0d\re")).isEqualTo("a\nb c d\ne");
    }

    /** Dropped, "5" and "10" would print as "510". */
    @Test
    void everyKindOfLineBreak_andSpace_keepsNumbersApart() {
        for (String lineBreak : new String[] {"\u000B", "\f", "\u0085", "\u2028", "\u2029"}) {
            assertThat(clean("5" + lineBreak + "10")).isEqualTo("5\n10");
        }
        for (String space : new String[] {"\u2009", "\u202F", "\u2003", "\u3000"}) {
            assertThat(clean("5" + space + "10")).isEqualTo("5 10");
        }
    }

    /** "[?] Diabetes" would read as a suspected diagnosis. */
    @Test
    void bulletsAndArrowsTheFontsLack_printAsOnesTheyHave() {
        assertThat(clean("● a\n▪ b\n■ c\n◦ d\n► e\n\uF0B7 f\n\uF0A7 g")).isEqualTo("• a\n• b\n• c\n• d\n• e\n• f\n• g");
        assertThat(clean("a ⇒ b ➔ c ✔")).isEqualTo("a → b → c ✓");
        assertThat(PrintableText.clean("● a", codePoint -> true)).as("the font has it").isEqualTo("● a");
    }

    @Test
    void whatTheFontsLack_leavesOneMarkPerRun() {
        assertThat(clean("ok 😀👍 end")).isEqualTo("ok [?] end");
        assertThat(clean("👨‍👩‍👧")).isEqualTo("[?]");
        assertThat(clean("❤️")).as("the variation selector goes with the heart").isEqualTo("❤");
    }

    /** Something was written there, so it isn't lost without a mark. */
    @Test
    void charactersWithoutAMeaning_leaveAMark() {
        assertThat(clean("a\uD800b")).isEqualTo("a[?]b");
        assertThat(clean("a\uE000b")).as("private use: a symbol font's own sign").isEqualTo("a[?]b");
        assertThat(clean("a\u0378b")).isEqualTo("a[?]b");
    }

    @Test
    void ordinaryText_staysAsWritten() {
        assertThat(clean("مُحَمَّد β ≥ 38°")).isEqualTo("مُحَمَّد β ≥ 38°");
        assertThat(clean(null)).isEmpty();
    }

    private static String clean(String raw) {
        return PrintableText.clean(raw, codePoint -> codePoint < 0x2000 || "•→✓❤≥".indexOf(codePoint) >= 0 || codePoint == 0xE000);
    }
}
