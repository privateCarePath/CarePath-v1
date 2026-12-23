package com.carepath.patient;

import java.time.LocalDate;
import java.time.Period;

import com.carepath.identity.NationalIdParser;
import com.carepath.identity.ParsedNationalId;
import com.carepath.repository.PatientRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.PersonIdentityService;

import org.springframework.stereotype.Component;

/** The rules for a patient's ID, the same whether it comes with a new file or later. */
@Component
class PatientIdentities {

    /** An ID that passed its checks: a decoded national ID, or a passport number. The other is null. */
    record Checked(ParsedNationalId nationalId, String passportNumber) {

        /** From the national ID; a passport tells us none. */
        LocalDate birthDate() {
            return nationalId == null ? null : nationalId.dateOfBirth();
        }

        @Override
        public String toString() {
            return "Checked[redacted]";
        }
    }

    private final PatientRepository patients;
    private final PersonIdentityService persons;

    PatientIdentities(PatientRepository patients, PersonIdentityService persons) {
        this.patients = patients;
        this.persons = persons;
    }

    /** The format, and the age: decoded from a national ID, attested by the desk for a passport. */
    Checked check(String identifierType, String nationalId, String passportNumber, Boolean adultAttested,
                  LocalDate today) {
        if (Patient.PASSPORT.equals(identifierType)) {
            if (!Boolean.TRUE.equals(adultAttested)) {
                throw new DomainException(DomainError.ADULT_ATTESTATION_REQUIRED);
            }
            return new Checked(null, passportNumber);
        }
        ParsedNationalId parsed = NationalIdParser.parse(nationalId, today);
        if (Period.between(parsed.dateOfBirth(), today).getYears() < PatientService.ADULT_AGE) {
            throw new DomainException(DomainError.MINOR_NOT_SUPPORTED_IN_BETA);
        }
        return new Checked(parsed, null);
    }

    /**
     * The person this ID names, for a file that is about to be theirs. Refuses when they already have one
     * at this clinic. The caller holds the clinic's file-number lock, so two desks can't both pass.
     */
    long claim(Checked id, String fullName, String phone, LocalDate today) {
        if (id.nationalId() == null) {
            patients.findByIdentifierTypeAndPassportNumber(Patient.PASSPORT, id.passportNumber())
                    .ifPresent(existing -> refuse(existing, today));
            return persons.createWithoutNationalId(fullName, null).getId();
        }
        long personId = persons.findOrCreateByNationalId(id.nationalId(), fullName, phone).getId();
        patients.findByPersonId(personId).ifPresent(existing -> refuse(existing, today));
        return personId;
    }

    private static void refuse(Patient existing, LocalDate today) {
        throw DuplicatePatientException.exists(PatientService.summary(existing, today));
    }
}
