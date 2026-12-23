package com.carepath.repository;

import java.util.Optional;

import com.carepath.portal.PatientAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Portal accounts, one per person. Not tenant-scoped: an account belongs to no clinic. */
public interface PatientAccountRepository extends JpaRepository<PatientAccount, Long> {

    /** Only the id, so nothing stale is cached before {@link #lock}. */
    @Query("SELECT a.id FROM PatientAccount a WHERE a.personId = :personId")
    Optional<Long> findIdByPersonId(@Param("personId") Long personId);

    /** By (lower-case) email. */
    Optional<PatientAccount> findByEmail(String email);

    /**
     * Creates the person's account unless they have one. Two desks doing it at once both
     * succeed: the later insert waits for the earlier, then does nothing. (Catching the
     * unique violation instead would leave the transaction aborted.)
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO patient_account (person_id) VALUES (:personId) ON CONFLICT (person_id) DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("personId") Long personId);

    /**
     * Makes everything that changes one account run one at a time: giving and removing
     * access, setup, and session refreshes. A transaction-scoped advisory lock, released at
     * commit or rollback; ids past the int range fold onto a shared key, which only
     * serialises. Read the account after taking it, not before.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('patient_account'), CAST(:id % 2147483647 AS integer))) l",
            nativeQuery = true)
    Integer lock(@Param("id") Long id);
}
