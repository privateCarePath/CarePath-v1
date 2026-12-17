package com.carepath.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A logged request must never carry the national ID, the passport number or the mobile. */
class PatientDtoToStringTest {

    @Test
    void registerRequest_redactsIdentifiersAndPhone() {
        RegisterPatientRequest request = new RegisterPatientRequest("NATIONAL_ID", "29001010100113", "AB1234567",
                "Mona Ali", "01001234567", "12 Nile St", "Cairo", true, false);

        String text = request.toString();

        assertThat(text).doesNotContain("29001010100113", "AB1234567", "01001234567", "12 Nile St");
        assertThat(text).contains("NATIONAL_ID");
    }

    @Test
    void registerRequest_normalisesArabicDigitsSpacesAndCase() {
        RegisterPatientRequest request = new RegisterPatientRequest("PASSPORT", " ٢٩٠ ٠١ ", " ab ١٢٣٤٥ ",
                "  Mona   Ali ", "٠١٠٠ ١٢٣-٤٥٦٧", null, null, true, false);

        assertThat(request.nationalId()).isEqualTo("29001");
        assertThat(request.passportNumber()).isEqualTo("AB12345");
        assertThat(request.fullName()).isEqualTo("Mona Ali");
        assertThat(request.phone()).isEqualTo("01001234567");
    }

    @Test
    void summary_hasNoFullPhone() {
        PatientSummary summary = new PatientSummary(1L, 2L, "Mona Ali", 30, "F", "4567");
        assertThat(summary.toString()).doesNotContain("4567").doesNotContain("Mona Ali");
    }
}
