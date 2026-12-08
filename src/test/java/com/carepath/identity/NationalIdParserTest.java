package com.carepath.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class NationalIdParserTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    @Test
    void parsesAValidNumber() {
        ParsedNationalId id = NationalIdParser.parse("29001011234567", TODAY);

        assertThat(id.digits()).isEqualTo("29001011234567");
        assertThat(id.dateOfBirth()).isEqualTo(LocalDate.of(1990, 1, 1));
        assertThat(id.gender()).isEqualTo("F");
    }

    @Test
    void parsesAMaleTwentyFirstCenturyNumber() {
        ParsedNationalId id = NationalIdParser.parse("30512310112351", TODAY);

        assertThat(id.dateOfBirth()).isEqualTo(LocalDate.of(2005, 12, 31));
        assertThat(id.gender()).isEqualTo("M");
    }

    @Test
    void acceptsArabicIndicDigitsAndSpaces() {
        ParsedNationalId plain = NationalIdParser.parse("29001011234567", TODAY);

        assertThat(NationalIdParser.parse("٢٩٠٠١٠١١٢٣٤٥٦٧", TODAY)).isEqualTo(plain);
        assertThat(NationalIdParser.parse("۲۹۰۰۱۰۱۱۲۳۴۵۶۷", TODAY)).isEqualTo(plain);
        assertThat(NationalIdParser.parse(" 2900 1011 2345 67 ", TODAY)).isEqualTo(plain);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "2900101123456",     // 13 digits
            "290010112345678",   // 15 digits
            "19001011234567",    // century 1
            "29002301234567",    // 30 February
            "32701011234567",    // 2027, after today
            "29001019934567",    // governorate 99
            "2900101123456A",
            "+2900101123456",
            "2900-101-1234567",
    })
    void rejectsInvalid(String raw) {
        assertThatThrownBy(() -> NationalIdParser.parse(raw, TODAY))
                .isInstanceOfSatisfying(DomainException.class,
                        ex -> assertThat(ex.error()).isEqualTo(DomainError.NATIONAL_ID_INVALID));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2900101123456",
            "290010112345678",
            "19001011234567",
            "29002301234567",
            "32701011234567",
            "29001019934567",
            "2900101123456A",
            "+2900101123456",
            "2900-101-1234567",
    })
    void failuresNeverCarryTheInput(String raw) {
        DomainException ex = catchThrowableOfType(DomainException.class, () -> NationalIdParser.parse(raw, TODAY));

        for (String rendered : new String[] {ex.getMessage(), ex.toString()}) {
            Matcher runs = Pattern.compile("\\d{7,}").matcher(raw.replaceAll("\\D", " "));
            while (runs.find()) {
                assertThat(rendered).doesNotContain(runs.group().substring(0, 7));
            }
            assertThat(rendered).doesNotContainPattern("\\d{7,}");
        }
    }

    @Test
    void toStringIsRedacted() {
        assertThat(NationalIdParser.parse("29001011234567", TODAY).toString())
                .isEqualTo("ParsedNationalId[redacted]")
                .doesNotContain("29001011234567");
    }
}
