package com.carepath.appointment;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.carepath.patient.Patient;
import com.carepath.patient.PatientFiles;
import com.carepath.repository.AppointmentEventRepository;
import com.carepath.repository.AppointmentRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Takes a patient off the doctor's list once their visit is written (APT-7), in the visit's own transaction. */
@Component
public class AppointmentVisits {

    private final AppointmentRepository appointments;
    private final AppointmentEventRepository events;
    private final AppointmentViews views;
    private final PatientFiles files;

    AppointmentVisits(AppointmentRepository appointments, AppointmentEventRepository events, AppointmentViews views,
                      PatientFiles files) {
        this.appointments = appointments;
        this.events = events;
        this.views = views;
        this.files = files;
    }

    /**
     * This doctor recorded a visit of this patient at this time. If two of the patient's files are on the list, the
     * one that got furthest is done: the state's order is the day's. If none is, but somebody pressed "Done" before
     * the visit was written, the visit belongs to that turn (QUE-7), which itself doesn't change.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recorded(Patient file, long doctorId, OffsetDateTime at, long visitId) {
        List<Long> ids = files.together(file).stream().map(Patient::getId).toList();
        Set<AppointmentStatus> openOrDone = EnumSet.copyOf(AppointmentStatus.OPEN);
        openOrDone.add(AppointmentStatus.DONE);
        List<Appointment> theirs = appointments.lockOfPatient(doctorId, ClinicDay.of(at), ids, openOrDone);
        Optional<Appointment> open = theirs.stream().filter(row -> row.getStatus().isOpen())
                .max(Comparator.comparing(Appointment::getStatus));
        if (open.isPresent()) {
            AppointmentStatus from = open.get().getStatus();
            open.get().become(AppointmentStatus.DONE, doctorId);
            events.save(new AppointmentEvent(open.get(), from, visitId, doctorId));
            return;
        }
        Map<Long, AppointmentHistory> histories = views.histories(theirs);
        theirs.stream().filter(row -> Boolean.TRUE.equals(histories.get(row.getId()).withoutVisit()))
                .max(Comparator.comparing(row -> histories.get(row.getId()).endedAt()))
                .ifPresent(done -> events.save(new AppointmentEvent(done, AppointmentStatus.DONE, visitId, doctorId)));
    }
}
