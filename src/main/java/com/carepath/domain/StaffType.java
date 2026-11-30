package com.carepath.domain;

/**
 * The kinds of authority a {@link StaffRole} grants. D12 limits the Beta to these
 * four; the schema's CHECK matches.
 */
public enum StaffType {
    ADMIN,
    DOCTOR,
    NURSE,
    RECEPTIONIST;

    /** A doctor's grant must name a specialty (API and {@code ck_staff_role_doctor_specialty}). */
    public boolean requiresSpecialty() {
        return this == DOCTOR;
    }
}
