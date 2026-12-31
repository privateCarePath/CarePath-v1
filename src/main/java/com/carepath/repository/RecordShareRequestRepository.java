package com.carepath.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.carepath.share.OpenShare;
import com.carepath.share.RecordShareRequest;
import com.carepath.share.ShareOfferRow;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The codes doctors asked for. Not tenant-scoped, because the patient's phone finds one by its hash: staff code
 * passes a file it already loaded through the tenant filter, and the caller's own login.
 */
public interface RecordShareRequestRepository extends Repository<RecordShareRequest, Long> {

    RecordShareRequest save(RecordShareRequest request);

    /** One doctor's requests are made one at a time, so that a double click doesn't leave two codes open. */
    @NativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('record_share_request'), "
            + "CAST(:doctorId % 2147483647 AS integer))) l")
    Integer lockDoctor(@Param("doctorId") long doctorId);

    /** Ends the doctor's open code for this file, if any. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RecordShareRequest q SET q.replacedAt = :now WHERE q.appUserId = :doctorId AND q.patientId = :fileId "
            + "AND q.usedAt IS NULL AND q.refusedAt IS NULL AND q.replacedAt IS NULL")
    int replaceOpen(@Param("doctorId") long doctorId, @Param("fileId") long fileId, @Param("now") OffsetDateTime now);

    /**
     * Until when the doctor's newest code works. A refused one counts as working: the doctor isn't told (SHR-4).
     */
    @NativeQuery("""
            SELECT q.expires_at FROM record_share_request q
            WHERE q.app_user_id = :doctorId AND q.patient_id = :fileId AND q.used_at IS NULL AND q.expires_at > now()
              AND q.id = (SELECT max(n.id) FROM record_share_request n
                          WHERE n.app_user_id = :doctorId AND n.patient_id = :fileId)""")
    Optional<Instant> findWaitingUntil(@Param("doctorId") long doctorId, @Param("fileId") long fileId);

    /** Takes the row, so that two presses on one code follow each other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RecordShareRequest> findByTokenHash(String tokenHash);

    /**
     * Who asks with this code, only while it works for this session's account: not used, refused, replaced or
     * expired, for a file of the account's own person, by a doctor who could still ask.
     */
    @NativeQuery("SELECT s.id AS \"requestId\", u.full_name AS \"doctorName\", r.specialty AS \"doctorSpecialty\", "
            + "f.name AS \"clinic\" FROM record_share_request s "
            + "JOIN patient_account a ON a.id = :accountId AND a.status = 'ACTIVE' "
            + "AND a.credential_version = :credentialVersion " + OpenShare.STILL_GOOD
            + "WHERE s.token_hash = :tokenHash AND s.used_at IS NULL AND s.refused_at IS NULL "
            + "AND s.replaced_at IS NULL AND s.expires_at > now()")
    Optional<ShareOfferRow> findOffer(@Param("tokenHash") String tokenHash, @Param("accountId") long accountId,
                                      @Param("credentialVersion") int credentialVersion);
}
