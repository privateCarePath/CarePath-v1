package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.portal.PatientSetupToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Portal setup links, found by hash on a public request. */
public interface PatientSetupTokenRepository extends JpaRepository<PatientSetupToken, Long> {

    Optional<PatientSetupToken> findByTokenHash(String tokenHash);

    /** Only the account, so nothing stale is cached before its lock is taken. */
    @Query("SELECT t.patientAccountId FROM PatientSetupToken t WHERE t.tokenHash = :hash")
    Optional<Long> findAccountIdByTokenHash(@Param("hash") String hash);

    /** The open (unused, not superseded) link given for one clinic file. It may have expired. */
    Optional<PatientSetupToken> findByPatientIdAndUsedAtIsNullAndSupersededAtIsNull(Long patientId);

    /** Uses the link exactly once: open, not expired, not superseded. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientSetupToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL "
            + "AND t.supersededAt IS NULL AND t.expiresAt > :now")
    int claim(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** Closes the account's open link, whichever clinic gave it, so a new one leaves no other live. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientSetupToken t SET t.supersededAt = :now WHERE t.patientAccountId = :accountId "
            + "AND t.usedAt IS NULL AND t.supersededAt IS NULL")
    int supersedeOpen(@Param("accountId") Long accountId, @Param("now") OffsetDateTime now);

    /** Closes the open link given for one clinic file, if any. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientSetupToken t SET t.supersededAt = :now WHERE t.patientId = :patientId "
            + "AND t.usedAt IS NULL AND t.supersededAt IS NULL")
    int supersedeOpenForPatient(@Param("patientId") Long patientId, @Param("now") OffsetDateTime now);
}
