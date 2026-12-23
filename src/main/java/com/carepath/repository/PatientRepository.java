package com.carepath.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import com.carepath.patient.Patient;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Patients of the bound clinic. Tenant-scoped: every query runs under the facility
 * filter, so another clinic's patient is simply not found (a 404, never a 403).
 * Search composes its criteria as a specification, which the filter also covers.
 */
public interface PatientRepository extends TenantScopedRepository<Patient, Long>, JpaSpecificationExecutor<Patient> {

    /** A file that waits for its patient's ID, as literals: with parameters Postgres can't use their index. */
    String WAITING = "p.identifierType = 'NONE' and p.mainPatientId is null";

    Optional<Patient> findByPersonId(Long personId);

    Optional<Patient> findByFileNo(Long fileNo);

    Optional<Patient> findByIdentifierTypeAndPassportNumber(String identifierType, String passportNumber);

    List<Patient> findTop5ByNormalizedFullNameAndPhoneAndMainPatientIdIsNullOrderByIdAsc(String normalizedFullName, String phone);

    List<Patient> findTop5ByNormalizedFullNameAndBirthDateAndMainPatientIdIsNullOrderByIdAsc(
            String normalizedFullName, LocalDate birthDate);

    /** The files a doctor linked to this one. */
    List<Patient> findByMainPatientIdOrderByFileNoAsc(long mainPatientId);

    /** The waiting files that come after {@code (at, id)}, newest first. */
    @Query("select p from Patient p where " + WAITING + " and (p.createdAt, p.id) < (:at, :id) "
            + "order by p.createdAt desc, p.id desc")
    List<Patient> findWaitingAfter(@Param("at") OffsetDateTime at, @Param("id") long id, Limit limit);

    @Query("select count(p) from Patient p where " + WAITING)
    long countWaiting();
}
