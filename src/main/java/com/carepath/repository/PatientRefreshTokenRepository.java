package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.portal.PatientRefreshToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Patient-portal refresh tokens, found by hash. */
public interface PatientRefreshTokenRepository extends JpaRepository<PatientRefreshToken, Long> {

    Optional<PatientRefreshToken> findByTokenHash(String tokenHash);

    /** Only the account, so nothing stale is cached before its lock is taken. */
    @Query("SELECT t.patientAccountId FROM PatientRefreshToken t WHERE t.tokenHash = :hash")
    Optional<Long> findAccountIdByTokenHash(@Param("hash") String hash);

    /** Consumes a token exactly once: of two concurrent refreshes only one changes the row. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientRefreshToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL "
            + "AND t.revokedAt IS NULL AND t.expiresAt > :now")
    int claim(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** Revokes every open token of an account: the response to a replay, and to a new password. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientRefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.patientAccountId = :accountId AND t.revokedAt IS NULL")
    int revokeAllForAccount(@Param("accountId") Long accountId, @Param("now") OffsetDateTime now,
                          @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PatientRefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.tokenHash = :hash AND t.revokedAt IS NULL")
    int revokeByHash(@Param("hash") String hash, @Param("now") OffsetDateTime now, @Param("reason") String reason);
}
