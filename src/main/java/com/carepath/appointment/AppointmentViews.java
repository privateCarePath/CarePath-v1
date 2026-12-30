package com.carepath.appointment;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.carepath.patient.Patient;
import com.carepath.patient.PatientInput;
import com.carepath.repository.AppointmentEventRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.web.dto.AppointmentResponse;

import org.springframework.stereotype.Component;

/**
 * Appointments as the API answers them, with the name in the patient's file and the times from its steps: at most
 * three queries for a list.
 */
@Component
class AppointmentViews {

    private final PatientRepository patients;
    private final AppointmentEventRepository events;

    AppointmentViews(PatientRepository patients, AppointmentEventRepository events) {
        this.patients = patients;
        this.events = events;
    }

    /** What the steps of each say, by the appointment's id. */
    Map<Long, AppointmentHistory> histories(Collection<Appointment> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<AppointmentEvent>> steps = events
                .findByAppointmentIdInOrderByIdAsc(rows.stream().map(Appointment::getId).toList()).stream()
                .collect(Collectors.groupingBy(AppointmentEvent::getAppointmentId));
        return rows.stream().collect(Collectors.toMap(Appointment::getId,
                row -> AppointmentHistory.of(row.getStatus(), steps.getOrDefault(row.getId(), List.of()))));
    }

    /** {@code own}: the caller is the doctor whose list it is, who alone learns whether a visit was written (QUE-10). */
    List<AppointmentResponse> of(Collection<Appointment> rows, Map<Long, AppointmentHistory> histories, boolean own) {
        Map<Long, Patient> files = byId(rows.stream().map(Appointment::getPatientId).filter(Objects::nonNull).toList());
        // An emergency file that was linked since the booking: the patient's own file has the name.
        Map<Long, Patient> main = byId(files.values().stream().map(Patient::getMainPatientId).filter(Objects::nonNull).toList());
        return rows.stream().map(row -> {
            Patient file = row.getPatientId() == null ? null : files.get(row.getPatientId());
            return response(row, histories.get(row.getId()), own,
                    file == null || file.getMainPatientId() == null ? file : main.get(file.getMainPatientId()));
        }).toList();
    }

    AppointmentResponse of(Appointment row, boolean own) {
        return of(List.of(row), histories(List.of(row)), own).getFirst();
    }

    private Map<Long, Patient> byId(Collection<Long> ids) {
        Map<Long, Patient> byId = new HashMap<>();
        if (!ids.isEmpty()) {
            patients.findAllById(ids).forEach(patient -> byId.put(patient.getId(), patient));
        }
        return byId;
    }

    private static AppointmentResponse response(Appointment row, AppointmentHistory history, boolean own, Patient file) {
        boolean known = file != null;
        // Done without ever being called is what only a visit does, so whoever isn't told of visits isn't told this.
        boolean tellsCall = own || row.getStatus() != AppointmentStatus.DONE;
        return new AppointmentResponse(row.getId(), row.getDoctorId(), row.getDay(), row.getNumber(), row.getTime(),
                row.getStatus(), known ? file.getId() : null, known ? file.getFileNo() : null,
                known ? file.getFullName() : row.getFullName(), known ? null : row.getPhone(),
                known ? PatientInput.lastFour(file.getPhone()) : null, row.getNote(), row.getVersion(),
                history.arrivedAt(), tellsCall ? history.calledAt() : null, history.endedAt(), own ? history.withoutVisit() : null);
    }
}
