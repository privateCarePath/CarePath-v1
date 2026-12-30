package com.carepath.appointment;

import java.util.Set;

/** Where an appointment stands, and what may follow (APT-6, QUE-1). Stored by name. */
public enum AppointmentStatus {

    BOOKED,
    /** The patient has arrived. */
    WAITING,
    WITH_DOCTOR,
    /** The visit was recorded, or someone said that the patient is done. */
    DONE,
    /** Called off, or, once the patient had arrived, they left. */
    CANCELLED,
    NO_SHOW;

    /** The patient is still expected, or is here. */
    public static final Set<AppointmentStatus> OPEN = Set.of(BOOKED, WAITING, WITH_DOCTOR);

    /** The patient is in the clinic. */
    static final Set<AppointmentStatus> HERE = Set.of(WAITING, WITH_DOCTOR);

    public boolean isOpen() {
        return OPEN.contains(this);
    }

    public boolean canBecome(AppointmentStatus next) {
        return switch (this) {
            case BOOKED -> next == WAITING || next == CANCELLED || next == NO_SHOW;
            case WAITING -> next == WITH_DOCTOR || next == BOOKED || next == CANCELLED;
            case WITH_DOCTOR -> next == DONE || next == WAITING || next == CANCELLED;
            // They came late, or it was the wrong line.
            case NO_SHOW -> next == WAITING || next == BOOKED;
            case CANCELLED -> next == BOOKED;
            // Pressed by mistake, or for the wrong line.
            case DONE -> next == WITH_DOCTOR;
        };
    }
}
