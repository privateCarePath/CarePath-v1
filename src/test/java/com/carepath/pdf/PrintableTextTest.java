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

    /** Word stores its bullets and boxes as numbers that only its own symbol fonts understand. */
    @Test
    void wordsOwnSigns_printAsWhatTheyShow() {
        assertThat(clean("\uF0B7 a\n\uF0A7 b\n\uF0D8 c")).isEqualTo("• a\n• b\n• c");
        assertThat(clean("\uF0A8 a \uF06F b \uF0FE c \uF0FD d")).isEqualTo("☐ a ☐ b ☑ c ☒ d");
        assertThat(clean("\uF0FC \uF0FB \uF0E0")).isEqualTo("✔ ✘ →");
        assertThat(clean("⬜ a ⬛ b ✅ c ❎ d")).isEqualTo("☐ a ■ b ✔ c ☒ d");
    }

    /** "1[?] tablet" would look like doubt about the dose. */
    @Test
    void phoneKeycapNumbers_printAsNumbers() {
        assertThat(clean("1\uFE0F\u20E3 قرص")).isEqualTo("1 قرص");
    }

    /** The library measures a text without a space again for every line, which can take minutes. */
    @Test
    void endlessTextFromBothScripts_getsLineBreaks_andLosesNothing() {
        for (String endless : new String[] {"اa".repeat(5_000), "نبض70".repeat(2_000), "ا٣".repeat(5_000)}) {
            String clean = clean(endless);

            assertThat(clean.replace("\n", "")).isEqualTo(endless);
            assertThat(clean.split("\n")).allMatch(line -> line.length() <= 400);
        }
        assertThat(clean("نبض70".repeat(2_000)).split("\n")).as("words and numbers stay whole")
                .allMatch(line -> line.matches("(70)?(نبض70)*(نبض)?"));
    }

    @Test
    void ordinaryTextFromBothScripts_getsNoLineBreaks() {
        String sentence = "ضغط120/80ونبض70،أخذParacetamol500mg(قرصين). ";
        assertThat(clean(sentence.repeat(200))).isEqualTo(sentence.repeat(200));
        assertThat(clean("W".repeat(10_000))).isEqualTo("W".repeat(10_000));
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
        return PrintableText.clean(raw, codePoint -> codePoint < 0x2000 || "•→☐☑☒■✔✘❤≥".indexOf(codePoint) >= 0 || codePoint == 0xE000);
    }
}
