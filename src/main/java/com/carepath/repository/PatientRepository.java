package com.carepath.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.carepath.patient.Patient;

/**
 * Patients of the bound clinic. Tenant-scoped: every query runs under the facility
 * filter, so another clinic's patient is simply not found (a 404, never a 403).
 */
public interface PatientRepository extends TenantScopedRepository<Patient, Long> {

    Optional<Patient> findByPersonId(Long personId);

    Optional<Patient> findByIdentifierTypeAndPassportNumber(String identifierType, String passportNumber);

    List<Patient> findTop5ByNormalizedFullNameAndPhoneOrderByIdAsc(String normalizedFullName, String phone);

    List<Patient> findTop5ByNormalizedFullNameAndBirthDateOrderByIdAsc(String normalizedFullName, LocalDate birthDate);
}
