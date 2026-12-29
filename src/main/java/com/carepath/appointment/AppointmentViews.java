package com.carepath.appointment;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.carepath.patient.Patient;
import com.carepath.patient.PatientInput;
import com.carepath.repository.PatientRepository;
import com.carepath.web.dto.AppointmentResponse;

import org.springframework.stereotype.Component;

/** Appointments as the API answers them, with the name in the patient's file: at most two queries for a list. */
@Component
class AppointmentViews {

    private final PatientRepository patients;

    AppointmentViews(PatientRepository patients) {
        this.patients = patients;
    }

    List<AppointmentResponse> of(Collection<Appointment> rows) {
        Map<Long, Patient> files = byId(rows.stream().map(Appointment::getPatientId).filter(Objects::nonNull).toList());
        // An emergency file that was linked since the booking: the patient's own file has the name.
        Map<Long, Patient> main = byId(files.values().stream().map(Patient::getMainPatientId).filter(Objects::nonNull).toList());
        return rows.stream().map(row -> {
            Patient file = row.getPatientId() == null ? null : files.get(row.getPatientId());
            return response(row, file == null || file.getMainPatientId() == null ? file : main.get(file.getMainPatientId()));
        }).toList();
    }

    AppointmentResponse of(Appointment row) {
        return of(List.of(row)).getFirst();
    }

    private Map<Long, Patient> byId(Collection<Long> ids) {
        Map<Long, Patient> byId = new HashMap<>();
        if (!ids.isEmpty()) {
            patients.findAllById(ids).forEach(patient -> byId.put(patient.getId(), patient));
        }
        return byId;
    }

    private static AppointmentResponse response(Appointment row, Patient file) {
        boolean known = file != null;
        return new AppointmentResponse(row.getId(), row.getDoctorId(), row.getDay(), row.getNumber(), row.getTime(),
                row.getStatus(), known ? file.getId() : null, known ? file.getFileNo() : null,
                known ? file.getFullName() : row.getFullName(), known ? null : row.getPhone(),
                known ? PatientInput.lastFour(file.getPhone()) : null, row.getNote(), row.getVersion());
    }
}
