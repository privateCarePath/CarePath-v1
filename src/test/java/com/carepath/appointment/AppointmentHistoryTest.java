package com.carepath.appointment;

import static com.carepath.appointment.AppointmentStatus.BOOKED;
import static com.carepath.appointment.AppointmentStatus.CANCELLED;
import static com.carepath.appointment.AppointmentStatus.DONE;
import static com.carepath.appointment.AppointmentStatus.NO_SHOW;
import static com.carepath.appointment.AppointmentStatus.WAITING;
import static com.carepath.appointment.AppointmentStatus.WITH_DOCTOR;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** What the steps of an appointment say (QUE-5, QUE-10). Step n happens at minute n. */
class AppointmentHistoryTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-30T16:00:00Z");
    private static final long MONA = 1;
    private static final long KARIM = 2;

    private final List<AppointmentEvent> steps = new ArrayList<>();

    @Test
    void arrivalCallAndEnd() {
        step(null, BOOKED).step(BOOKED, WAITING);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(2), null, null, null, null));
        step(WAITING, WITH_DOCTOR);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(2), minute(3), null, null, null));
        visit(WITH_DOCTOR, 7L);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(2), minute(3), minute(4), false, null));
    }

    @Test
    void calledOffBeforeArriving_orLeftAfter() {
        step(null, BOOKED).step(BOOKED, CANCELLED);
        assertThat(now()).isEqualTo(new AppointmentHistory(null, null, minute(2), null, null));
        step(CANCELLED, BOOKED).step(BOOKED, WAITING).step(WAITING, CANCELLED);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(4), null, minute(5), null, null));
    }

    @Test
    void backToBooked_forgetsTheDay_andNoShowCanStillArrive() {
        step(null, WAITING).step(WAITING, BOOKED);
        assertThat(now()).isEqualTo(AppointmentHistory.UNKNOWN);
        step(BOOKED, NO_SHOW).step(NO_SHOW, WAITING);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(4), null, null, null, null));
    }

    @Test
    void sentBack_keepsTheArrival_untilAnotherDoctorsList() {
        step(null, WAITING).step(WAITING, WITH_DOCTOR).step(WITH_DOCTOR, WAITING);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), null, null, null, 3L));
        // Only the time was changed.
        step(WAITING, WAITING);
        assertThat(now().sentBack()).isEqualTo(3L);
        add(WAITING, WAITING, KARIM, null);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), null, null, null, null));
    }

    @Test
    void done_withoutAVisit_untilOneIsWritten() {
        step(null, WAITING).step(WAITING, WITH_DOCTOR).step(WITH_DOCTOR, DONE);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), minute(2), minute(3), true, null));
        visit(DONE, 7L);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), minute(2), minute(3), false, null));
        // Undone, then pressed again: its visit is still its visit.
        step(DONE, WITH_DOCTOR);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), minute(2), null, null, null));
        step(WITH_DOCTOR, DONE);
        assertThat(now().withoutVisit()).isFalse();
        assertThat(now().endedAt()).isEqualTo(minute(6));
    }

    /** The doctor wrote the visit of someone nobody had called, and it was undone. */
    @Test
    void undoneWithoutACall_isWithTheDoctorSinceTheUndo() {
        step(null, WAITING);
        visit(WAITING, 7L);
        step(DONE, WITH_DOCTOR);
        assertThat(now()).isEqualTo(new AppointmentHistory(minute(1), minute(3), null, null, null));
    }

    /** The version before this one changes rows and writes no steps. */
    @Test
    void whatIsMissing_isNotGuessed() {
        assertThat(AppointmentHistory.of(DONE, List.of())).isEqualTo(AppointmentHistory.UNKNOWN);
        step(null, WAITING);
        assertThat(AppointmentHistory.of(DONE, steps)).isEqualTo(AppointmentHistory.UNKNOWN);
        // It was called without a step, and finished with one.
        step(WITH_DOCTOR, DONE);
        assertThat(now()).isEqualTo(new AppointmentHistory(null, null, minute(2), true, null));
    }

    @Test
    void next_isTheLowestNumber_andWhoeverWasSentBackComesLast() {
        Appointment one = row(1, WAITING);
        Appointment two = row(2, WAITING);
        Appointment three = row(3, WAITING);
        Appointment inside = row(4, WITH_DOCTOR);
        List<Appointment> rows = List.of(three, inside, two, one);
        assertThat(AppointmentHistory.next(rows, Map.of())).contains(one);
        assertThat(AppointmentHistory.next(rows, Map.of(1L, back(9)))).contains(two);
        assertThat(AppointmentHistory.next(rows, Map.of(1L, back(9), 2L, back(8)))).contains(three);
        assertThat(AppointmentHistory.next(rows, Map.of(1L, back(9), 2L, back(8), 3L, back(10)))).contains(two);
        assertThat(AppointmentHistory.next(List.of(inside), Map.of())).isEmpty();
    }

    // ------------------------------------------------------------------

    private AppointmentHistory now() {
        return AppointmentHistory.of(steps.getLast().getTo(), steps);
    }

    private AppointmentHistoryTest step(AppointmentStatus from, AppointmentStatus to) {
        return add(from, to, MONA, null);
    }

    private void visit(AppointmentStatus from, long visit) {
        add(from, DONE, MONA, visit);
    }

    private AppointmentHistoryTest add(AppointmentStatus from, AppointmentStatus to, long doctor, Long visit) {
        Appointment row = Appointment.forFile(5, null, 6);
        row.place(doctor, LocalDate.of(2026, 12, 30), 1);
        row.become(to, 6);
        AppointmentEvent step = new AppointmentEvent(row, from, visit, 6);
        ReflectionTestUtils.setField(step, "id", steps.size() + 1L);
        ReflectionTestUtils.setField(step, "createdAt", minute(steps.size() + 1));
        steps.add(step);
        return this;
    }

    private static OffsetDateTime minute(int minute) {
        return START.plusMinutes(minute);
    }

    private static AppointmentHistory back(long step) {
        return new AppointmentHistory(null, null, null, null, step);
    }

    private static Appointment row(int number, AppointmentStatus status) {
        Appointment row = Appointment.forFile(number, null, 6);
        row.place(MONA, LocalDate.of(2026, 12, 30), number);
        row.become(status, 6);
        ReflectionTestUtils.setField(row, "id", (long) number);
        return row;
    }
}
