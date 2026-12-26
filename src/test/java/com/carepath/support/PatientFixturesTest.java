package com.carepath.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PatientFixturesTest {

    /** The integration tests share one database: a repeated number is the same person to every clinic. */
    @Test
    void nationalId_neverRepeatsInARun() {
        assertThat(Stream.generate(() -> PatientFixtures.nationalId(1980)).limit(2_000)).doesNotHaveDuplicates();
    }
}
