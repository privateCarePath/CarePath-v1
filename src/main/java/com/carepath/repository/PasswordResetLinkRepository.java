package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.carepath.domain.PasswordResetLink;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Reset links. Unscoped: a public request finds one by hash with no tenant bound. */
public interface PasswordResetLinkRepository extends JpaRepository<PasswordResetLink, Long> {

    Optional<PasswordResetLink> findByTokenHash(String tokenHash);

    /** Uses the link exactly once: open, not expired, and made for the password the login still has (SER-6). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PasswordResetLink l SET l.usedAt = :now WHERE l.tokenHash = :hash AND l.usedAt IS NULL "
            + "AND l.expiresAt > :now AND l.credentialVersion = :credentialVersion")
    int claim(@Param("hash") String hash, @Param("credentialVersion") int credentialVersion,
              @Param("now") OffsetDateTime now);
}
