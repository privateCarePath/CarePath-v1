package com.carepath.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.carepath.patient.Patient;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Patients of the bound clinic. Tenant-scoped: every query runs under the facility
 * filter, so another clinic's patient is simply not found (a 404, never a 403).
 * Search composes its criteria as a specification, which the filter also covers.
 */
public interface PatientRepository extends TenantScopedRepository<Patient, Long>, JpaSpecificationExecutor<Patient> {

    Optional<Patient> findByPersonId(Long personId);

    Optional<Patient> findByFileNo(Long fileNo);

    Optional<Patient> findByIdentifierTypeAndPassportNumber(String identifierType, String passportNumber);

    List<Patient> findTop5ByNormalizedFullNameAndPhoneOrderByIdAsc(String normalizedFullName, String phone);

    List<Patient> findTop5ByNormalizedFullNameAndBirthDateOrderByIdAsc(String normalizedFullName, LocalDate birthDate);
}
