package eg.wmsolutions.hospital.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextTest {
    @Test
    void arabicDigitsBecomeLatin() {
        assertThat(Text.latinDigits("٠١٠١٢٣٤٥٦٧٨")).isEqualTo("01012345678");
        assertThat(Text.latinDigits("۱۲۳")).isEqualTo("123");
        assertThat(Text.latinDigits("٩٫١")).isEqualTo("9.1");
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertThat(Text.likeEscape("50%_a!")).isEqualTo("50!%!_a!!");
    }

    @Test
    void blankBecomesNull() {
        assertThat(Text.clean("   ")).isNull();
        assertThat(Text.clean(" x ")).isEqualTo("x");
    }
}
