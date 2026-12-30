package com.carepath.appointment;

import static com.carepath.appointment.AppointmentStatus.BOOKED;
import static com.carepath.appointment.AppointmentStatus.CANCELLED;
import static com.carepath.appointment.AppointmentStatus.DONE;
import static com.carepath.appointment.AppointmentStatus.NO_SHOW;
import static com.carepath.appointment.AppointmentStatus.WAITING;
import static com.carepath.appointment.AppointmentStatus.WITH_DOCTOR;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The table of APT-6 and QUE-1, every pair. */
class AppointmentStatusTest {

    private static final Map<AppointmentStatus, Set<AppointmentStatus>> STEPS = Map.of(
            BOOKED, Set.of(WAITING, CANCELLED, NO_SHOW),
            WAITING, Set.of(WITH_DOCTOR, BOOKED, CANCELLED),
            WITH_DOCTOR, Set.of(DONE, WAITING, CANCELLED),
            NO_SHOW, Set.of(WAITING, BOOKED),
            CANCELLED, Set.of(BOOKED),
            DONE, Set.of(WITH_DOCTOR));

    @Test
    void onlyTheseSteps() {
        assertThat(STEPS).containsOnlyKeys(AppointmentStatus.values());
        for (AppointmentStatus from : AppointmentStatus.values()) {
            for (AppointmentStatus to : AppointmentStatus.values()) {
                assertThat(from.canBecome(to)).as("%s to %s", from, to).isEqualTo(STEPS.get(from).contains(to));
            }
        }
    }

    @Test
    void threeAreOpen() {
        assertThat(Arrays.stream(AppointmentStatus.values()).filter(AppointmentStatus::isOpen))
                .containsExactly(BOOKED, WAITING, WITH_DOCTOR);
        assertThat(AppointmentStatus.OPEN).containsExactlyInAnyOrder(BOOKED, WAITING, WITH_DOCTOR);
    }
}
