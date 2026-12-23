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
        assertThat(clean("a\uE000b")).as("private use: a symbol font's bullet, say").isEqualTo("a[?]b");
        assertThat(clean("a\u0378b")).isEqualTo("a[?]b");
    }

    @Test
    void ordinaryText_staysAsWritten() {
        assertThat(clean("مُحَمَّد β ≥ 38°")).isEqualTo("مُحَمَّد β ≥ 38°");
        assertThat(clean(null)).isEmpty();
    }

    private static String clean(String raw) {
        return PrintableText.clean(raw, codePoint -> codePoint < 0x3000 || codePoint == 0xE000);
    }
}
