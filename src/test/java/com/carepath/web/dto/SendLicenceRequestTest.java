package com.carepath.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.carepath.licence.DoctorLicence;
import com.carepath.licence.Syndicate;
import org.junit.jupiter.api.Test;

/** LIC-7: the number is folded to ASCII, and no text form of anything that carries it shows it. */
class SendLicenceRequestTest {

    @Test
    void theNumber_isTrimmedAndInAsciiDigits() {
        assertThat(new SendLicenceRequest(Syndicate.DOCTORS, " ٢٠٤-۴۱۷ ").number()).isEqualTo("204-417");
        assertThat(new SendLicenceRequest(Syndicate.DOCTORS, null).number()).isNull();
    }

    @Test
    void noToString_showsTheNumber() {
        DoctorLicence licence = new DoctorLicence(1, 2, Syndicate.DOCTORS, "204417");
        assertThat(new SendLicenceRequest(Syndicate.DOCTORS, "204417").toString()).doesNotContain("204417");
        assertThat(licence.toString()).doesNotContain("204417");
        assertThat(MyLicenceResponse.of(Optional.of(licence)).toString()).doesNotContain("204417");
    }
}
