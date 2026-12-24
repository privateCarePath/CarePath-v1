package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import com.carepath.audit.ClinicFile;
import com.carepath.portal.PatientAccountLink;
import com.carepath.portal.PatientOnFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Which clinic files an account sees. Not tenant-scoped, because the portal reads across
 * clinics: staff code must pass a patient id it already loaded through the tenant filter.
 */
public interface PatientAccountLinkRepository extends JpaRepository<PatientAccountLink, Long> {

    Optional<PatientAccountLink> findByPatientIdAndUnlinkedAtIsNull(Long patientId);

    List<PatientAccountLink> findByPatientAccountIdAndUnlinkedAtIsNull(Long patientAccountId);

    /** The files the account reads now, one per linked clinic, for the access log. */
    @Query("SELECT new com.carepath.audit.ClinicFile(l.facilityId, l.patientId, a.personId) "
            + "FROM PatientAccountLink l JOIN PatientAccount a ON a.id = l.patientAccountId "
            + "WHERE l.patientAccountId = :accountId AND l.unlinkedAt IS NULL ORDER BY l.id")
    List<ClinicFile> findActiveFiles(@Param("accountId") long accountId);

    /** Ends one file's active link, if any. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientAccountLink l SET l.unlinkedAt = :now, l.unlinkedByStaffRoleId = :staffRoleId, "
            + "l.unlinkReason = :reason WHERE l.patientId = :patientId AND l.unlinkedAt IS NULL")
    int unlinkPatient(@Param("patientId") Long patientId, @Param("staffRoleId") Long staffRoleId,
                      @Param("reason") String reason, @Param("now") OffsetDateTime now);

    /** Ends every active link of the account except the one to {@code patientId}'s file (no staff member did it). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientAccountLink l SET l.unlinkedAt = :now, l.unlinkReason = :reason "
            + "WHERE l.patientAccountId = :accountId AND l.patientId <> :patientId AND l.unlinkedAt IS NULL")
    int unlinkAllExcept(@Param("accountId") Long accountId, @Param("patientId") Long patientId,
                        @Param("reason") String reason, @Param("now") OffsetDateTime now);

    /** The patient's name as the newest linked clinic wrote it. Native: the portal binds no tenant. */
    @Query(value = "SELECT p.full_name FROM patient_account_link l JOIN patient p ON p.id = l.patient_id "
            + "WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL "
            + "ORDER BY l.linked_at DESC, l.id DESC LIMIT 1", nativeQuery = true)
    Optional<String> findPatientName(@Param("accountId") long accountId);

    /** Whose history it is, from the same file as {@link #findPatientName}. */
    @Query(value = "SELECT p.full_name AS \"fullName\", p.birth_date AS \"birthDate\" "
            + "FROM patient_account_link l JOIN patient p ON p.id = l.patient_id "
            + "WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL "
            + "ORDER BY l.linked_at DESC, l.id DESC LIMIT 1", nativeQuery = true)
    Optional<PatientOnFile> findPatientOnFile(@Param("accountId") long accountId);
}
