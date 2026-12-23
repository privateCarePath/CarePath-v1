package com.carepath.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;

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
        PatientSummary summary = new PatientSummary(1L, 2L, "Mona Ali", 30, "F", "4567", "NATIONAL_ID");
        assertThat(summary.toString()).doesNotContain("4567").doesNotContain("Mona Ali");
    }

    @Test
    void openWithoutId_showsNothingTyped() {
        OpenWithoutIdRequest request = new OpenWithoutIdRequest("Mona Ali", "01001234567", "F", "blue jacket", false);
        assertThat(request.toString()).doesNotContain("Mona Ali", "01001234567", "blue jacket");
    }

    @Test
    void addIdentity_showsTheTypeOnly() {
        AddIdentityRequest request = new AddIdentityRequest("NATIONAL_ID", "29001010100113", "AB1234567", "Mona Ali",
                "01001234567", true, false);
        assertThat(request.toString()).contains("NATIONAL_ID")
                .doesNotContain("29001010100113", "AB1234567", "Mona Ali", "01001234567");
    }

    @Test
    void waitingPatient_showsIdsOnly() {
        WaitingPatient waiting = new WaitingPatient(1L, 2L, "Mona Ali", "F", "blue jacket", OffsetDateTime.now());
        assertThat(waiting.toString()).doesNotContain("Mona Ali", "blue jacket").contains("fileNo=2");
        assertThat(new WaitingPatientPage(List.of(waiting), 1, null).toString()).doesNotContain("Mona Ali", "blue jacket");
    }
}
