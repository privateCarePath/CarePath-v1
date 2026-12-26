package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.domain.RefreshToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * On a replay: revokes every open token of a user that came from the same password as the replayed
     * one. In one statement, so a password set at the same moment keeps its new session.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.userId = :userId AND t.credentialVersion = :credentialVersion AND t.revokedAt IS NULL")
    int revokeFamily(@Param("userId") Long userId, @Param("credentialVersion") int credentialVersion,
                     @Param("now") OffsetDateTime now, @Param("reason") String reason);

    /** Revokes every open token of a user: their password was set. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.userId = :userId AND t.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") OffsetDateTime now,
                         @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
            + "WHERE t.tokenHash = :hash AND t.revokedAt IS NULL")
    int revokeByHash(@Param("hash") String hash, @Param("now") OffsetDateTime now, @Param("reason") String reason);

    /** How many rows the nightly clean-up deleted. */
    interface Purged {
        long getSessions();

        long getLinks();

        long getLockouts();
    }

    /**
     * Deletes the spent sign-in rows of every realm (REL-9). The app's database user can't delete, so the
     * function of V20 does it. In a transaction of its own that may write, unlike a query's default.
     */
    @Transactional
    @Query(value = "SELECT sessions, links, lockouts FROM purge_spent_credentials()", nativeQuery = true)
    Purged purgeSpent();
}
