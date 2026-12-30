package com.carepath.appointment;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the steps of one appointment say about where it is now (QUE-5, QUE-10). Null is "not known" or "not yet":
 * the version of the app before events wrote rows without them.
 *
 * @param withoutVisit only of a turn that is done
 * @param sentBack     when this doctor called the patient and put them back on the list: the higher, the later
 */
record AppointmentHistory(OffsetDateTime arrivedAt, OffsetDateTime calledAt, OffsetDateTime endedAt,
                          Boolean withoutVisit, Long sentBack) {

    static final AppointmentHistory UNKNOWN = new AppointmentHistory(null, null, null, null, null);

    /** The steps of an appointment that is in this state now, oldest first. */
    static AppointmentHistory of(AppointmentStatus now, List<AppointmentEvent> steps) {
        OffsetDateTime arrived = null;
        OffsetDateTime called = null;
        OffsetDateTime ended = null;
        Long sentBack = null;
        boolean visited = false;
        AppointmentEvent last = null;
        for (AppointmentEvent step : steps) {
            boolean unbroken = last != null && last.getTo() == step.getFrom();
            if (!unbroken || step.getTo() == AppointmentStatus.BOOKED) {
                // A step is missing before this one, or the patient is expected again: nothing before it counts.
                arrived = null;
                called = null;
                ended = null;
                sentBack = null;
                visited = false;
            }
            boolean sameDoctor = last != null && last.getDoctorId().equals(step.getDoctorId());
            switch (step.getTo()) {
                case BOOKED -> { }
                case WAITING -> {
                    if (step.getFrom() == AppointmentStatus.WITH_DOCTOR) {
                        called = null;
                        sentBack = step.getId();
                    } else if (step.getFrom() == AppointmentStatus.WAITING) {
                        // Moved: the next doctor hasn't called them yet.
                        sentBack = sameDoctor ? sentBack : null;
                    } else {
                        arrived = step.getCreatedAt();
                        ended = null;
                    }
                }
                case WITH_DOCTOR -> {
                    // From Done it is an undo, and the call was the first one, if there was one.
                    called = step.getFrom() == AppointmentStatus.DONE && called != null ? called : step.getCreatedAt();
                    ended = null;
                }
                case DONE -> {
                    ended = step.getFrom() == AppointmentStatus.DONE ? ended : step.getCreatedAt();
                    visited |= step.getVisitId() != null;
                }
                case CANCELLED, NO_SHOW -> ended = step.getCreatedAt();
            }
            last = step;
        }
        if (last == null || last.getTo() != now) {
            return UNKNOWN;
        }
        return new AppointmentHistory(arrived, called, ended, now == AppointmentStatus.DONE ? !visited : null, sentBack);
    }

    /**
     * Whom "Next" calls: the lowest number that waits, and those who were already called and sent back only after
     * all the others, the first one sent back first (QUE-5).
     */
    static Optional<Appointment> next(Collection<Appointment> rows, Map<Long, AppointmentHistory> histories) {
        return rows.stream().filter(row -> row.getStatus() == AppointmentStatus.WAITING)
                .min(Comparator.comparing((Appointment row) -> histories.getOrDefault(row.getId(), UNKNOWN).sentBack(),
                        Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Appointment::getNumber));
    }
}
