package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.appointment.AppointmentEvent;

/** The steps of the bound clinic's appointments. Tenant-scoped and append-only. */
public interface AppointmentEventRepository extends TenantScopedRepository<AppointmentEvent, Long> {

    /** Every step of these appointments, oldest first. */
    List<AppointmentEvent> findByAppointmentIdInOrderByIdAsc(Collection<Long> appointmentIds);
}
