package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.domain.RefreshToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Staff refresh tokens. Unscoped: found by hash on a request with no tenant. */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Consumes a token exactly once (AUTH-R19): one conditional UPDATE, so of two
     * concurrent refreshes only one changes a row.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL "
            + "AND t.revokedAt IS NULL AND t.expiresAt > :now")
    int claim(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** Revokes every open token of a user: legacy's "family" on replay, and logout of all sessions. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.userId = :userId AND t.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") OffsetDateTime now,
                         @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.tokenHash = :hash AND t.revokedAt IS NULL")
    int revokeByHash(@Param("hash") String hash, @Param("now") OffsetDateTime now, @Param("reason") String reason);
}
