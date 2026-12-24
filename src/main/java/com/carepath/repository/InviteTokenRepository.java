package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import com.carepath.domain.InviteToken;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Invite tokens. Unscoped: acceptance finds a token by hash with no tenant bound. */
public interface InviteTokenRepository extends JpaRepository<InviteToken, Long> {

    Optional<InviteToken> findByTokenHash(String tokenHash);

    /** The open (unused, not superseded) invite of each user in one facility: at most one per user. */
    @Query("SELECT t FROM InviteToken t WHERE t.facilityId = :facilityId AND t.userId IN :userIds "
            + "AND t.usedAt IS NULL AND t.supersededAt IS NULL")
    List<InviteToken> findOpen(@Param("facilityId") Long facilityId,
                               @Param("userIds") java.util.Collection<Long> userIds);

    /** Uses the invite exactly once (AUTH-R12): open, not expired, not superseded. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InviteToken t SET t.usedAt = :now WHERE t.tokenHash = :hash AND t.usedAt IS NULL "
            + "AND t.supersededAt IS NULL AND t.expiresAt > :now")
    int claim(@Param("hash") String hash, @Param("now") OffsetDateTime now);

    /** Closes the user's open invite, if any, so a new one (or a cancel) leaves no live link. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InviteToken t SET t.supersededAt = :now WHERE t.userId = :userId AND t.usedAt IS NULL "
            + "AND t.supersededAt IS NULL")
    int supersedeOpen(@Param("userId") Long userId, @Param("now") OffsetDateTime now);

    /**
     * Moves the expiry of every open invite of one facility out to {@code until},
     * never earlier: an invite that already runs past it keeps its own time. Expired
     * but unused invites count as open, so a link that lapsed during a slow review
     * works again once the clinic is verified.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InviteToken t SET t.expiresAt = :until WHERE t.facilityId = :facilityId "
            + "AND t.purpose = com.carepath.domain.LinkPurpose.INVITE AND t.usedAt IS NULL "
            + "AND t.supersededAt IS NULL AND t.expiresAt < :until")
    int extendOpen(@Param("facilityId") Long facilityId, @Param("until") OffsetDateTime until);
}
