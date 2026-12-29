package com.carepath.appointment;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;

import com.carepath.patient.Patient;
import com.carepath.patient.PatientFiles;
import com.carepath.repository.AppointmentRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Takes a patient off the doctor's list once their visit is written (APT-7), in the visit's own transaction. */
@Component
public class AppointmentVisits {

    private final AppointmentRepository appointments;
    private final PatientFiles files;

    AppointmentVisits(AppointmentRepository appointments, PatientFiles files) {
        this.appointments = appointments;
        this.files = files;
    }

    /**
     * This doctor recorded a visit of this patient at this time. If two of the patient's files are on the list, the
     * one that got furthest is done: the state's order is the day's.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recorded(Patient file, long doctorId, OffsetDateTime at) {
        List<Long> ids = files.together(file).stream().map(Patient::getId).toList();
        appointments.lockOfPatient(doctorId, ClinicDay.of(at), ids, AppointmentStatus.OPEN).stream()
                .max(Comparator.comparing(Appointment::getStatus))
                .ifPresent(appointment -> appointment.become(AppointmentStatus.DONE, doctorId));
    }
}
