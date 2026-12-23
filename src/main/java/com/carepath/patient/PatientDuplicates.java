package com.carepath.patient;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import com.carepath.repository.PatientRepository;

import org.springframework.stereotype.Component;

/** Finds the clinic's files that look like the person at the desk, for the warning before a new file. */
@Component
class PatientDuplicates {

    private static final int CANDIDATE_LIMIT = 5;

    private final PatientRepository patients;

    PatientDuplicates(PatientRepository patients) {
        this.patients = patients;
    }

    /**
     * Refuses when a file here has the same normalised name with the same mobile or birth date. A name or
     * mobile that isn't known matches nothing, and {@code except} (null for a new file) is never a match for
     * itself. The caller runs this under the clinic's file-number lock.
     */
    void requireNone(String normalizedName, String phone, LocalDate birthDate, Long except, LocalDate today) {
        if (normalizedName == null) {
            return;
        }
        Stream<Patient> byPhone = phone == null ? Stream.empty()
                : patients.findTop5ByNormalizedFullNameAndPhoneAndMainPatientIdIsNullOrderByIdAsc(normalizedName, phone)
                        .stream();
        Stream<Patient> byBirthDate = birthDate == null ? Stream.empty()
                : patients.findTop5ByNormalizedFullNameAndBirthDateAndMainPatientIdIsNullOrderByIdAsc(normalizedName,
                        birthDate).stream();
        // One session, so the same file found twice is the same object.
        List<Patient> found = Stream.concat(byPhone, byBirthDate).distinct()
                .filter(file -> !file.getId().equals(except)).limit(CANDIDATE_LIMIT).toList();
        if (!found.isEmpty()) {
            throw DuplicatePatientException.possible(
                    found.stream().map(p -> PatientService.summary(p, today)).toList());
        }
    }
}
