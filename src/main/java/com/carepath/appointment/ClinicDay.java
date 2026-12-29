package com.carepath.appointment;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The day a clinic is working, in Cairo. It ends at 05:00, not at midnight: many clinics open in the evening
 * and see their last patients after twelve (APT-4).
 */
@Component
public class ClinicDay {

    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    private static final LocalTime START = LocalTime.of(5, 0);

    private final Clock clock;

    @Autowired
    public ClinicDay() {
        this(Clock.systemUTC());
    }

    ClinicDay(Clock clock) {
        this.clock = clock;
    }

    public LocalDate today() {
        return of(OffsetDateTime.now(clock));
    }

    /** The clinic day this moment belongs to. */
    public static LocalDate of(OffsetDateTime at) {
        // On the wall clock, so the hour that daylight saving takes or gives changes nothing.
        return at.atZoneSameInstant(CAIRO).toLocalDateTime().minus(Duration.ofSeconds(START.toSecondOfDay())).toLocalDate();
    }

    /** The first moment of this clinic day. */
    public static OffsetDateTime startOf(LocalDate day) {
        return day.atTime(START).atZone(CAIRO).toOffsetDateTime();
    }
}
