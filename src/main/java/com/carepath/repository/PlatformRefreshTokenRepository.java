package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.domain.PlatformRefreshToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Platform-operator refresh tokens, found by hash. */
public interface PlatformRefreshTokenRepository extends JpaRepository<PlatformRefreshToken, Long> {

    Optional<PlatformRefreshToken> findByTokenHash(String tokenHash);

    /** Consumes a token exactly once: of two concurrent refreshes only one changes the row. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PlatformRefreshToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL "
            + "AND t.revokedAt IS NULL AND t.expiresAt > :now")
    int claim(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** Revokes every open token of an operator: the response to a replay. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PlatformRefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.platformAdminId = :adminId AND t.revokedAt IS NULL")
    int revokeAllForAdmin(@Param("adminId") Long adminId, @Param("now") OffsetDateTime now,
                          @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PlatformRefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.tokenHash = :hash AND t.revokedAt IS NULL")
    int revokeByHash(@Param("hash") String hash, @Param("now") OffsetDateTime now, @Param("reason") String reason);
}
