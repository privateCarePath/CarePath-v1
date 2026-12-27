package com.carepath.patient;

import java.util.List;
import java.util.stream.Stream;

import com.carepath.repository.PatientRepository;

import org.springframework.stereotype.Component;

/**
 * Which files belong to one patient. An emergency file that a doctor linked keeps its visits; whoever reads
 * the patient's main file, or asks who a visit is about, follows the link here (EMG-4, 14).
 */
@Component
public class PatientFiles {

    private final PatientRepository patients;

    public PatientFiles(PatientRepository patients) {
        this.patients = patients;
    }

    /** The files linked to this one, by file number. */
    public List<Patient> linkedTo(long patientId) {
        return patients.findByMainPatientIdOrderByFileNoAsc(patientId);
    }

    /** Every file of the same patient, whichever of them this is: the main one first, then the linked ones. */
    public List<Patient> together(Patient file) {
        Patient main = file.getMainPatientId() == null ? file : mainOf(file);
        return Stream.concat(Stream.of(main), linkedTo(main.getId()).stream()).toList();
    }

    /** The person behind this file: its own, or its main file's. Null while nobody knows. */
    public Long personOf(Patient file) {
        return file.getMainPatientId() == null ? file.getPersonId() : mainOf(file).getPersonId();
    }

    /** The main file of a linked one. The database keeps both in one clinic. */
    Patient mainOf(Patient linked) {
        return patients.findById(linked.getMainPatientId()).orElseThrow();
    }
}
