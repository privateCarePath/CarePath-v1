package com.carepath.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** APT-4: an evening clinic that runs past midnight keeps its day until 05:00 in Cairo. */
class ClinicDayTest {

    @ParameterizedTest
    @CsvSource({
            // Winter: UTC+2.
            "2026-12-29T21:00:00Z, 2026-12-29",
            "2026-12-29T22:30:00Z, 2026-12-29",
            "2026-12-30T02:59:59Z, 2026-12-29",
            "2026-12-30T03:00:00Z, 2026-12-30",
            // Summer: UTC+3.
            "2026-07-02T01:59:59Z, 2026-07-01",
            "2026-07-02T02:00:00Z, 2026-07-02",
            // The night the clocks go forward (the last Friday of April) and back (the last Thursday of October).
            "2026-04-24T01:59:59Z, 2026-04-23",
            "2026-04-24T02:00:00Z, 2026-04-24",
            "2026-10-30T02:59:59Z, 2026-10-29",
            "2026-10-30T03:00:00Z, 2026-10-30"})
    void theDayTurnsAtFive(Instant at, LocalDate day) {
        assertThat(new ClinicDay(Clock.fixed(at, ZoneOffset.UTC)).today()).isEqualTo(day);
        assertThat(ClinicDay.of(at.atOffset(ZoneOffset.ofHours(7)))).as("whatever offset it is written in").isEqualTo(day);
    }

    @Test
    void aDayStartsAtFive() {
        assertThat(ClinicDay.startOf(LocalDate.of(2026, 12, 29)).toInstant()).isEqualTo("2026-12-29T03:00:00Z");
        assertThat(ClinicDay.startOf(LocalDate.of(2026, 7, 1)).toInstant()).isEqualTo("2026-07-01T02:00:00Z");
        OffsetDateTime start = ClinicDay.startOf(LocalDate.of(2026, 4, 24));
        assertThat(ClinicDay.of(start)).isEqualTo("2026-04-24");
        assertThat(ClinicDay.of(start.minusSeconds(1))).isEqualTo("2026-04-23");
    }
}
